package app.cairn.documents.internal;

import app.cairn.documents.RejectionReason;
import java.io.IOException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.io.MemoryUsageSetting;
import org.apache.pdfbox.io.RandomAccessReadBufferedFile;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.encryption.InvalidPasswordException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Opens a PDF with PDFBox under a time limit and a memory cap, and counts its pages. Each parse
 * runs on its own thread so a hostile file cannot hold the request past the limit. PDFBox does not
 * stop when interrupted, so a timed-out parse keeps its thread until it returns; at most {@code
 * maxLiveParses} such threads exist, and past that new files are refused as busy without parsing.
 */
final class PdfInspector implements AutoCloseable {

  private static final Logger log = LoggerFactory.getLogger(PdfInspector.class);

  // PDFBox keeps at most this much stream data in memory and spills the rest to scratch files.
  private static final long MAX_PARSER_MEMORY = 16L * 1024 * 1024;
  private static final long MAX_PARSER_SCRATCH = 64L * 1024 * 1024;

  /** Opens the file and counts pages; the real one uses PDFBox, tests may slow it down. */
  @FunctionalInterface
  interface PageCounter {
    PdfInspection count(Path file, int maxPages) throws IOException, InterruptedException;
  }

  private final int maxPages;
  private final Duration timeout;
  private final int maxLiveParses;
  private final PageCounter counter;
  private final AtomicInteger live = new AtomicInteger();
  private final AtomicInteger threadNumber = new AtomicInteger();
  private final Set<Thread> liveThreads = ConcurrentHashMap.newKeySet();

  PdfInspector(int maxPages, Duration timeout, int maxLiveParses, Path scratchDirectory) {
    this(maxPages, timeout, maxLiveParses, new PdfBoxPageCounter(scratchDirectory));
  }

  PdfInspector(int maxPages, Duration timeout, int maxLiveParses, PageCounter counter) {
    if (maxLiveParses < 1) {
      throw new IllegalArgumentException("maxLiveParses must be at least 1");
    }
    this.maxPages = maxPages;
    this.timeout = Objects.requireNonNull(timeout, "timeout");
    this.maxLiveParses = maxLiveParses;
    this.counter = Objects.requireNonNull(counter, "counter");
  }

  PdfInspection inspect(Path file) {
    if (!reserve()) {
      log.warn("pdf parser busy liveParses={}", live.get());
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
      // Any parser failure means the file is not a PDF we can read.
      return new PdfInspection.Refused(RejectionReason.NOT_A_PDF);
    } catch (InterruptedException e) {
      thread.interrupt();
      Thread.currentThread().interrupt();
      return new PdfInspection.Refused(RejectionReason.PARSE_TIMEOUT);
    }
  }

  /** Parses that have started and whose threads have not returned, timed out or not. */
  int liveParses() {
    return live.get();
  }

  @Override
  public void close() {
    liveThreads.forEach(Thread::interrupt);
  }

  private boolean reserve() {
    while (true) {
      int current = live.get();
      if (current >= maxLiveParses) {
        return false;
      }
      if (live.compareAndSet(current, current + 1)) {
        return true;
      }
    }
  }

  // The reservation is released only when the thread returns, never on a timeout.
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
                live.decrementAndGet();
              }
            },
            "pdf-inspect-" + threadNumber.incrementAndGet());
    thread.setDaemon(true);
    liveThreads.add(thread);
    try {
      thread.start();
    } catch (RuntimeException | Error e) {
      liveThreads.remove(thread);
      live.decrementAndGet();
      throw e;
    }
    return thread;
  }

  /** Counts pages by walking the page tree, so a false {@code /Count} cannot hide pages. */
  private record PdfBoxPageCounter(Path scratchDirectory) implements PageCounter {

    @Override
    public PdfInspection count(Path file, int maxPages) throws IOException {
      MemoryUsageSetting memory =
          MemoryUsageSetting.setupMixed(MAX_PARSER_MEMORY, MAX_PARSER_SCRATCH)
              .setTempDir(scratchDirectory.toFile());
      try (RandomAccessReadBufferedFile source = new RandomAccessReadBufferedFile(file.toFile());
          PDDocument document = Loader.loadPDF(source, "", null, null, memory.streamCache)) {
        if (document.isEncrypted()) {
          return new PdfInspection.Refused(RejectionReason.ENCRYPTED_PDF);
        }
        return countPages(document, maxPages);
      } catch (InvalidPasswordException e) {
        return new PdfInspection.Refused(RejectionReason.ENCRYPTED_PDF);
      }
    }

    private static PdfInspection countPages(PDDocument document, int maxPages) {
      int pages = 0;
      for (PDPage ignored : document.getPages()) {
        pages++;
        if (pages > maxPages) {
          return new PdfInspection.Refused(RejectionReason.TOO_MANY_PAGES);
        }
        if (Thread.currentThread().isInterrupted()) {
          return new PdfInspection.Refused(RejectionReason.PARSE_TIMEOUT);
        }
      }
      return pages == 0
          ? new PdfInspection.Refused(RejectionReason.NOT_A_PDF)
          : new PdfInspection.Accepted(pages);
    }
  }
}
