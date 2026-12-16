package app.cairn.extract.internal;

import java.io.OutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.io.MemoryUsageSetting;
import org.apache.pdfbox.io.RandomAccessReadBufferedFile;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;

/**
 * Test-only child for {@link ImageStreamNotDecodedTest}: opens the PDF the same way as the real
 * child and runs {@link ShapeCollector} on every page, printing one line per page: the result's
 * kind and, for shapes, their count. Started with the child's command line, so its heap is the
 * configured limit.
 */
public final class ShapeCollectingMain {

  private ShapeCollectingMain() {}

  public static void main(String[] args) throws Exception {
    PrintStream result = System.out;
    PrintStream nowhere =
        new PrintStream(OutputStream.nullOutputStream(), true, StandardCharsets.UTF_8);
    System.setOut(nowhere);
    System.setErr(nowhere);
    try (RandomAccessReadBufferedFile source =
            new RandomAccessReadBufferedFile(Path.of(args[0]).toFile());
        PDDocument document =
            Loader.loadPDF(
                source, "", null, null, MemoryUsageSetting.setupMainMemoryOnly().streamCache)) {
      for (PDPage page : document.getPages()) {
        result.println(
            switch (ShapeCollector.collect(page)) {
              case ShapeResult.Shapes shapes -> "shapes " + shapes.shapes().size();
              case ShapeResult.TooMany ignored -> "too_many";
              case ShapeResult.Rotated ignored -> "rotated";
              case ShapeResult.Failed ignored -> "failed";
            });
      }
    }
    result.flush();
  }
}
