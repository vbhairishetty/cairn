package app.cairn.extract.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.ByteArrayInputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.util.unit.DataSize;

/**
 * Criterion 3 (TM-01): the real child under a 64 MB heap extracts the text of a page that carries a
 * 1.2 GB image, because it never decodes images; a negative control that does decode the image
 * under the same heap runs out of memory, which proves the file would exhaust the heap.
 */
class ImageStreamNotDecodedTest {

  private static final String LINE =
      "Plan summary FAKE line beside a very large image, long enough to count";
  private static final DataSize HEAP = DataSize.ofMegabytes(64);

  @TempDir Path dataDir;

  @Test
  void theFileIsSmallButItsImageDecodesToOverAGigabyte() {
    byte[] pdf = ExtractTestPdfs.hugeImageWithTextLine(LINE);

    assertThat(pdf.length).isLessThan(64 * 1024);
  }

  @Test
  void theRealChildWithA64MegabyteHeapExtractsTheTextLine() {
    byte[] pdf = ExtractTestPdfs.hugeImageWithTextLine(LINE);

    ExtractionResult result =
        extractor(TextExtractorMain.class.getName())
            .extract(UUID.randomUUID(), new ByteArrayInputStream(pdf));

    assertThat(result).isInstanceOf(ExtractionResult.Cells.class);
    assertThat(((ExtractionResult.Cells) result).cells())
        .singleElement()
        .extracting(ExtractedCell::text)
        .isEqualTo(LINE);
  }

  @Test
  void aChildThatDecodesTheImageUnderTheSameHeapExitsWithTheOutOfMemoryStatus() throws Exception {
    IsolatedTextExtractor extractor = extractor(ImageDecodingMain.class.getName());
    Path file =
        Files.write(
            dataDir.resolve("extract").resolve("extract-" + UUID.randomUUID() + ".part"),
            ExtractTestPdfs.hugeImageWithTextLine(LINE));
    Process process = extractor.processBuilder(file).start();
    try {
      process.getOutputStream().close();

      assertThat(process.waitFor(60, TimeUnit.SECONDS)).isTrue();
      assertThat(process.exitValue()).isEqualTo(IsolatedTextExtractor.OUT_OF_MEMORY_EXIT);
    } finally {
      process.destroyForcibly().waitFor();
    }
  }

  private IsolatedTextExtractor extractor(String mainClass) {
    return new IsolatedTextExtractor(
        new ExtractProperties(
            dataDir.resolve("extract"), HEAP, DataSize.ofMegabytes(4), Duration.ofSeconds(60)),
        50,
        10L * 1024 * 1024,
        mainClass,
        Path.of(System.getProperty("java.home")),
        handle -> {},
        step -> {});
  }
}
