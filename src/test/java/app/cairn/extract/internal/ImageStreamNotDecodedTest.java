package app.cairn.extract.internal;

import static org.assertj.core.api.Assertions.assertThat;

import app.cairn.extract.internal.ExtractTestPdfs.Placement;
import java.io.ByteArrayInputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.util.unit.DataSize;

/**
 * Criterion 3 (TM-01): the real child under a 64 MB heap extracts the text of a page that carries a
 * huge image in each tested placement (image XObject, inline image, form XObject, Type3 glyph, JPX,
 * JBIG2 with globals, DCT, soft mask, tiling pattern), because it never decodes images. A negative
 * control that decodes the Flate image under the same heap runs out of memory, which proves the
 * file would exhaust the heap.
 */
class ImageStreamNotDecodedTest {

  private static final String LINE =
      "Plan summary FAKE line beside a very large image, long enough to count";
  private static final DataSize HEAP = DataSize.ofMegabytes(64);

  @TempDir Path dataDir;

  @ParameterizedTest
  @EnumSource(Placement.class)
  void everyPlacementIsASmallFile(Placement placement) {
    assertThat(ExtractTestPdfs.imageBomb(placement, LINE).length).isLessThan(64 * 1024);
  }

  /**
   * The production command and flags, with a 64 MB heap: the text comes back, no image is decoded.
   */
  @ParameterizedTest
  @EnumSource(Placement.class)
  void theRealChildWithA64MegabyteHeapExtractsTheTextLine(Placement placement) {
    byte[] pdf = ExtractTestPdfs.imageBomb(placement, LINE);

    ExtractionResult result =
        extractor(TextExtractorMain.class.getName())
            .extract(UUID.randomUUID(), new ByteArrayInputStream(pdf));

    assertThat(result).isInstanceOf(ExtractionResult.Cells.class);
    assertThat(((ExtractionResult.Cells) result).cells())
        .extracting(ExtractedCell::text)
        .contains(LINE);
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
