package app.cairn.documents.internal;

import app.cairn.documents.DocumentStorageException;
import app.cairn.documents.RejectionReason;
import java.io.IOException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Runs the page count of each upload under a time limit and a cap on concurrent parses. The count
 * itself runs in a separate Java process with a capped heap ({@link IsolatedPageCounter}), which is
 * the memory and CPU boundary for hostile files; this class bounds how many such processes exist
 * and how long a request waits for one.
 *
 * <p>Each parse runs on its own thread, and a parse counts as live from that thread's start until
 * it returns, which for the real counter is after its process has exited (a timed-out process is
 * killed and waited for). At most {@code maxLiveParses} parses are live. At the cap up to {@code
 * maxWaitingUploads} uploads wait, in arrival order and for at most {@code slotWait}, for one to
 * return; any other upload, or one whose wait runs out, is refused as busy without parsing.
 */
final class PdfInspector implements AutoCloseable {

  private static final Logger log = LoggerFactory.getLogger(PdfInspector.class);

  /** Opens the file and counts pages; the real one is isolated, tests may slow it down. */
  @FunctionalInterface
  interface PageCounter {
    PdfInspection count(Path file, int maxPages) throws IOException, InterruptedException;
  }

  private final int maxPages;
  private final Duration timeout;
  private final int maxLiveParses;
  private final Duration slotWait;
  private final int maxWaitingUploads;
  private final PageCounter counter;
  // One permit per live parse; fair, so waiting uploads are served in arrival order.
  private final Semaphore slots;
  private final AtomicInteger waiting = new AtomicInteger();
  private final AtomicInteger threadNumber = new AtomicInteger();
  private final Set<Thread> liveThreads = ConcurrentHashMap.newKeySet();

  PdfInspector(DocumentsProperties properties) {
    this(
        properties.maxPages(),
        properties.parseTimeout(),
        properties.maxLiveParses(),
        properties.parseSlotWait(),
        properties.maxWaitingUploads(),
        new IsolatedPageCounter(properties));
  }

  PdfInspector(
      int maxPages,
      Duration timeout,
      int maxLiveParses,
      Duration slotWait,
      int maxWaitingUploads,
      PageCounter counter) {
    if (maxLiveParses < 1) {
      throw new IllegalArgumentException("maxLiveParses must be at least 1");
    }
    this.maxPages = maxPages;
    this.timeout = Objects.requireNonNull(timeout, "timeout");
    this.maxLiveParses = maxLiveParses;
    this.slotWait = Objects.requireNonNull(slotWait, "slotWait");
    if (slotWait.isNegative()) {
      throw new IllegalArgumentException("slotWait must not be negative");
    }
    if (maxWaitingUploads < 0) {
      throw new IllegalArgumentException("maxWaitingUploads must not be negative");
    }
    this.maxWaitingUploads = maxWaitingUploads;
    this.slots = new Semaphore(maxLiveParses, true);
    this.counter = Objects.requireNonNull(counter, "counter");
  }

  PdfInspection inspect(Path file) {
    if (!acquireSlot()) {
      log.warn("pdf parser busy liveParses={}", liveParses());
      return new PdfInspection.Refused(RejectionReason.PARSER_BUSY);
    }
    CompletableFuture<PdfInspection> result = new CompletableFuture<>();
    Thread thread = start(file, result);
    try {
      return result.get(timeout.toNanos(), TimeUnit.NANOSECONDS);
    } catch (TimeoutException e) {
      thread.interrupt();
      return new PdfInspection.Refused(RejectionReason.PARSE_TIMEOUT);
    } catch (ExecutionException e) {
      if (e.getCause() instanceof InspectorFailedException failed) {
        // The inspector process crashed or printed nonsense: a server error, not the file's.
        log.error("pdf inspector failed errorType={}", failed.getClass().getSimpleName());
        throw new DocumentStorageException("upload could not be checked errorType=inspector");
      }
      if (e.getCause() instanceof VirtualMachineError error) {
        // The JVM ran short, not the file's fault: report a server error, never not_a_pdf.
        log.error("pdf parser failed errorType={}", error.getClass().getSimpleName());
        throw new DocumentStorageException(
            "upload could not be checked errorType=" + error.getClass().getSimpleName());
      }
      // Any other parser failure means the file is not a PDF we can read.
      return new PdfInspection.Refused(RejectionReason.NOT_A_PDF);
    } catch (InterruptedException e) {
      thread.interrupt();
      Thread.currentThread().interrupt();
      return new PdfInspection.Refused(RejectionReason.PARSE_TIMEOUT);
    }
  }

  /** Parses that have started and whose threads have not returned, timed out or not. */
  int liveParses() {
    return maxLiveParses - slots.availablePermits();
  }

  /** Uploads waiting for a free parse. */
  int waitingForSlot() {
    return waiting.get();
  }

  @Override
  public void close() {
    liveThreads.forEach(Thread::interrupt);
  }

  /**
   * Takes a free slot, or waits up to the slot wait when fewer than the waiter cap are already
   * waiting. An interrupt ends the wait at once and takes no slot.
   */
  private boolean acquireSlot() {
    try {
      // A zero timeout still honours fairness, so a newcomer never jumps the queue.
      if (slots.tryAcquire(0, TimeUnit.NANOSECONDS)) {
        return true;
      }
      if (waiting.incrementAndGet() > maxWaitingUploads) {
        waiting.decrementAndGet();
        return false;
      }
      try {
        return slots.tryAcquire(slotWait.toNanos(), TimeUnit.NANOSECONDS);
      } finally {
        waiting.decrementAndGet();
      }
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      return false;
    }
  }

  // The slot is released only when the thread returns, never on a timeout.
  private Thread start(Path file, CompletableFuture<PdfInspection> result) {
    Thread thread =
        new Thread(
            () -> {
              try {
                result.complete(counter.count(file, maxPages));
              } catch (Throwable e) {
                // Thread boundary: hostile input may raise any error, including StackOverflowError.
                result.completeExceptionally(e);
              } finally {
                liveThreads.remove(Thread.currentThread());
                slots.release();
              }
            },
            "pdf-inspect-" + threadNumber.incrementAndGet());
    thread.setDaemon(true);
    liveThreads.add(thread);
    try {
      thread.start();
    } catch (RuntimeException | Error e) {
      liveThreads.remove(thread);
      slots.release();
      throw e;
    }
    return thread;
  }
}
