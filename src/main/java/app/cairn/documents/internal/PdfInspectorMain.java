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
 * {@link IsolatedPageCounter} with fixed arguments: the generated file path and the page limit.
 *
 * <p>Output is exactly one of {@code accepted <pages>}, {@code too_many_pages}, {@code
 * encrypted_pdf} or {@code not_a_pdf}. Anything PDFBox or a logger would print is dropped, since it
 * can quote document bytes. An OutOfMemoryError ends the process with exit code 3 through {@code
 * -XX:+ExitOnOutOfMemoryError}.
 */
public final class PdfInspectorMain {

  private PdfInspectorMain() {}

  /** Arguments: the file to open and the most pages it may have. */
  public static void main(String[] args) {
    PrintStream result = System.out;
    PrintStream nowhere =
        new PrintStream(OutputStream.nullOutputStream(), true, StandardCharsets.UTF_8);
    System.setOut(nowhere);
    System.setErr(nowhere);
    result.println(inspect(Path.of(args[0]), Integer.parseInt(args[1])));
    result.flush();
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
