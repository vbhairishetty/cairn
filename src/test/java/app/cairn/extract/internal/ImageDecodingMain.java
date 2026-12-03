package app.cairn.extract.internal;

import java.io.OutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.io.MemoryUsageSetting;
import org.apache.pdfbox.io.RandomAccessReadBufferedFile;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.graphics.PDXObject;
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject;

/**
 * Test-only negative control for {@link ImageStreamNotDecodedTest}: opens the PDF the same way as
 * the real child and decodes the first page's image, which the real child never does. Started with
 * the child's command line, so its heap is the configured limit. Exits 0 if decoding succeeded.
 */
public final class ImageDecodingMain {

  private ImageDecodingMain() {}

  public static void main(String[] args) throws Exception {
    PrintStream nowhere =
        new PrintStream(OutputStream.nullOutputStream(), true, StandardCharsets.UTF_8);
    System.setOut(nowhere);
    System.setErr(nowhere);
    try (RandomAccessReadBufferedFile source =
            new RandomAccessReadBufferedFile(Path.of(args[0]).toFile());
        PDDocument document =
            Loader.loadPDF(
                source, "", null, null, MemoryUsageSetting.setupMainMemoryOnly().streamCache)) {
      PDXObject image = document.getPage(0).getResources().getXObject(COSName.getPDFName("Im1"));
      ((PDImageXObject) image).getImage();
    }
  }
}
