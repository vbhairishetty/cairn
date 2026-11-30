package app.cairn.documents.internal;

import app.cairn.documents.RejectionReason;
import java.io.IOException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Objects;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.io.MemoryUsageSetting;
import org.apache.pdfbox.io.RandomAccessReadBufferedFile;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.encryption.InvalidPasswordException;

/**
 * Opens a PDF with PDFBox under a time limit and a memory cap, and counts its pages. The parse runs
 * on its own thread so a hostile file cannot hold the request past the limit.
 */
final class PdfInspector implements AutoCloseable {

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
  private final PageCounter counter;
  private final ExecutorService executor = Executors.newCachedThreadPool(new ParserThreads());

  PdfInspector(int maxPages, Duration timeout, Path scratchDirectory) {
    this(maxPages, timeout, new PdfBoxPageCounter(scratchDirectory));
  }

  PdfInspector(int maxPages, Duration timeout, PageCounter counter) {
    this.maxPages = maxPages;
    this.timeout = Objects.requireNonNull(timeout, "timeout");
    this.counter = Objects.requireNonNull(counter, "counter");
  }

  PdfInspection inspect(Path file) {
    Future<PdfInspection> task = executor.submit(() -> counter.count(file, maxPages));
    try {
      return task.get(timeout.toNanos(), TimeUnit.NANOSECONDS);
    } catch (TimeoutException e) {
      task.cancel(true);
      return new PdfInspection.Refused(RejectionReason.PARSE_TIMEOUT);
    } catch (ExecutionException e) {
      // Any parser failure means the file is not a PDF we can read.
      return new PdfInspection.Refused(RejectionReason.NOT_A_PDF);
    } catch (InterruptedException e) {
      task.cancel(true);
      Thread.currentThread().interrupt();
      return new PdfInspection.Refused(RejectionReason.PARSE_TIMEOUT);
    }
  }

  @Override
  public void close() {
    executor.shutdownNow();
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

  private static final class ParserThreads implements ThreadFactory {
    private final AtomicInteger number = new AtomicInteger();

    @Override
    public Thread newThread(Runnable task) {
      Thread thread = new Thread(task, "pdf-inspect-" + number.incrementAndGet());
      thread.setDaemon(true);
      return thread;
    }
  }
}
