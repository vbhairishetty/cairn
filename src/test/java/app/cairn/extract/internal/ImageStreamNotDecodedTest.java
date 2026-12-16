package app.cairn.extract.internal;

import static org.assertj.core.api.Assertions.assertThat;

import app.cairn.extract.internal.ExtractTestPdfs.Placement;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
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
 * JBIG2 with globals, DCT, soft mask, tiling pattern, string /Subtype), because it never decodes
 * images. A negative control that decodes the Flate image under the same heap runs out of memory,
 * which proves the file would exhaust the heap. T-028a criterion 6: the shape collector, run on
 * every page of each placement in a child under the same heap, decodes nothing either.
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

  /**
   * T-028a criterion 6: the shape collector, run on every page in a child with the same flags and
   * heap, returns shapes for the bomb page without decoding the image.
   */
  @ParameterizedTest
  @EnumSource(Placement.class)
  void theShapeCollectorInAChildWithA64MegabyteHeapDoesNotDecodeTheImage(Placement placement)
      throws Exception {
    IsolatedTextExtractor extractor = extractor(ShapeCollectingMain.class.getName());
    Path file = write(ExtractTestPdfs.imageBomb(placement, LINE));
    Process process = extractor.processBuilder(file).start();
    try {
      process.getOutputStream().close();
      String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);

      assertThat(process.waitFor(60, TimeUnit.SECONDS)).isTrue();
      assertThat(process.exitValue()).isZero();
      assertThat(output.lines().toList())
          .hasSize(2)
          .first()
          .isEqualTo(placement == Placement.TILING_PATTERN ? "shapes 1" : "shapes 0");
    } finally {
      process.destroyForcibly().waitFor();
    }
  }

  @Test
  void aChildThatDecodesTheImageUnderTheSameHeapExitsWithTheOutOfMemoryStatus() throws Exception {
    IsolatedTextExtractor extractor = extractor(ImageDecodingMain.class.getName());
    Path file = write(ExtractTestPdfs.hugeImageWithTextLine(LINE));
    Process process = extractor.processBuilder(file).start();
    try {
      process.getOutputStream().close();

      assertThat(process.waitFor(60, TimeUnit.SECONDS)).isTrue();
      assertThat(process.exitValue()).isEqualTo(IsolatedTextExtractor.OUT_OF_MEMORY_EXIT);
    } finally {
      process.destroyForcibly().waitFor();
    }
  }

  private Path write(byte[] pdf) throws IOException {
    return Files.write(
        dataDir.resolve("extract").resolve("extract-" + UUID.randomUUID() + ".part"), pdf);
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
