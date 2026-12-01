package app.cairn.documents.internal;

import java.io.IOException;
import java.io.OutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.io.MemoryUsageSetting;
import org.apache.pdfbox.io.RandomAccessReadBufferedFile;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.encryption.InvalidPasswordException;

/**
 * Entry point of the inspector process: opens one PDF with PDFBox and prints one fixed line, so a
 * hostile file can exhaust only this process's heap and CPU, never the application's. Started by
 * {@link IsolatedPageCounter} with fixed arguments: the generated file path, the page limit and the
 * time limit.
 *
 * <p>Output is exactly one of {@code accepted <pages>}, {@code too_many_pages}, {@code
 * encrypted_pdf} or {@code not_a_pdf}. Anything PDFBox or a logger would print is dropped, since it
 * can quote document bytes. An OutOfMemoryError ends the process with exit code 3 through {@code
 * -XX:+ExitOnOutOfMemoryError}.
 */
public final class PdfInspectorMain {

  /** Exit status when the process halts itself at its deadline. */
  static final int DEADLINE_EXIT = 4;

  // How long after the parent's time limit the child halts itself if the parent is gone.
  private static final long GRACE_MILLIS = 2_000;

  private PdfInspectorMain() {}

  /** Arguments: the file to open, the most pages it may have, and the time limit in ms. */
  public static void main(String[] args) {
    startDeadline(Long.parseLong(args[2]) + GRACE_MILLIS);
    PrintStream result = System.out;
    PrintStream nowhere =
        new PrintStream(OutputStream.nullOutputStream(), true, StandardCharsets.UTF_8);
    System.setOut(nowhere);
    System.setErr(nowhere);
    result.println(inspect(Path.of(args[0]), Integer.parseInt(args[1])));
    result.flush();
  }

  // The parent kills this process at its time limit; if the parent crashed or was killed first,
  // nothing would, so the process halts itself a little later.
  private static void startDeadline(long millis) {
    Thread deadline =
        new Thread(
            () -> {
              try {
                Thread.sleep(millis);
              } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
              }
              Runtime.getRuntime().halt(DEADLINE_EXIT);
            },
            "inspector-deadline");
    deadline.setDaemon(true);
    deadline.start();
  }

  /** Opens the file and returns the result line. Package-private so tests can run it in-process. */
  static String inspect(Path file, int maxPages) {
    try {
      return open(file, maxPages);
    } catch (IOException | RuntimeException | StackOverflowError e) {
      // Any failure to read the file is the file's fault; memory exhaustion exits the process.
      return "not_a_pdf";
    }
  }

  private static String open(Path file, int maxPages) throws IOException {
    // The heap limit of this process bounds memory, so PDFBox keeps everything in memory.
    try (RandomAccessReadBufferedFile source = new RandomAccessReadBufferedFile(file.toFile());
        PDDocument document =
            Loader.loadPDF(
                source, "", null, null, MemoryUsageSetting.setupMainMemoryOnly().streamCache)) {
      if (document.isEncrypted()) {
        return "encrypted_pdf";
      }
      return countPages(document, maxPages);
    } catch (InvalidPasswordException e) {
      return "encrypted_pdf";
    }
  }

  // Walks the page tree, so a false /Count cannot hide pages.
  private static String countPages(PDDocument document, int maxPages) {
    int pages = 0;
    for (PDPage ignored : document.getPages()) {
      pages++;
      if (pages > maxPages) {
        return "too_many_pages";
      }
    }
    return pages == 0 ? "not_a_pdf" : "accepted " + pages;
  }
}
