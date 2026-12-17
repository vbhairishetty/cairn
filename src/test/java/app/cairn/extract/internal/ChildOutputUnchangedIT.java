package app.cairn.extract.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assumptions.assumeThat;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.util.unit.DataSize;

/**
 * T-028b criterion 10: the pin of the child's output. For each public SBC fixture, the real child,
 * started the way production starts it, prints byte for byte the output captured when the services
 * table reader was added ({@code child-output.sha256}; its content is checked by
 * ServicesTableGoldenIT). With every page's shapes refused, the child's steps print byte for byte
 * the line output of the child before that card ({@code child-output-lines.sha256}), so the
 * fallback is proved. Output is compared by SHA-256 and never printed. Without a fixture the test
 * skips locally and fails in CI.
 */
class ChildOutputUnchangedIT {

  private static final Path FIXTURES = Path.of("src/test/resources/fixtures/sbc");
  private static final Path CHECKSUMS = FIXTURES.resolve("child-output.sha256");
  private static final Path LINE_CHECKSUMS = FIXTURES.resolve("child-output-lines.sha256");

  @TempDir Path dataDir;

  @Test
  void everyManifestFixtureHasAChecksum() throws IOException {
    assertThat(entries(CHECKSUMS).stream().map(entry -> entry[1]).toList())
        .containsExactlyInAnyOrderElementsOf(
            entries(FIXTURES.resolve("MANIFEST")).stream().map(entry -> entry[1]).toList());
  }

  @Test
  void everyManifestFixtureHasALineOutputChecksum() throws IOException {
    assertThat(entries(LINE_CHECKSUMS).stream().map(entry -> entry[1]).toList())
        .containsExactlyInAnyOrderElementsOf(
            entries(FIXTURES.resolve("MANIFEST")).stream().map(entry -> entry[1]).toList());
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("lineChecksums")
  void withEveryShapeResultRefusedTheOutputIsTheLineOutput(String fixture, String expectedSha256)
      throws Exception {
    Path pdf = FIXTURES.resolve("pdf").resolve(fixture);
    // Skips only outside CI; in CI a missing fixture passes the assumption and fails the assertion.
    assumeThat(Files.isRegularFile(pdf) || System.getenv("CI") != null)
        .as("run scripts/fixtures/fetch-sbc-fixtures.sh to fetch the SBC fixtures")
        .isTrue();
    assertThat(pdf).as("the SBC fixtures must be fetched in CI").isRegularFile();

    TextExtractorMain.Result result =
        TextExtractorMain.run(pdf.toAbsolutePath(), 50, page -> new ShapeResult.TooMany());

    assertThat(result.exitCode()).isZero();
    ByteArrayOutputStream printed = new ByteArrayOutputStream();
    for (String line : result.lines()) {
      printed.write(line.getBytes(StandardCharsets.UTF_8));
      printed.write('\n');
    }
    assertThat(sha256(printed.toByteArray()))
        .as("SHA-256 of the line output")
        .isEqualTo(expectedSha256);
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("checksums")
  void theChildsOutputIsUnchanged(String fixture, String expectedSha256) throws Exception {
    Path pdf = FIXTURES.resolve("pdf").resolve(fixture);
    // Skips only outside CI; in CI a missing fixture passes the assumption and fails the assertion.
    assumeThat(Files.isRegularFile(pdf) || System.getenv("CI") != null)
        .as("run scripts/fixtures/fetch-sbc-fixtures.sh to fetch the SBC fixtures")
        .isTrue();
    assertThat(pdf).as("the SBC fixtures must be fetched in CI").isRegularFile();
    IsolatedTextExtractor extractor = extractor();
    Path file =
        Files.copy(
            pdf, dataDir.resolve("extract").resolve("extract-" + UUID.randomUUID() + ".part"));
    Process process = extractor.processBuilder(file).start();
    try {
      process.getOutputStream().close();
      byte[] output = process.getInputStream().readAllBytes();

      assertThat(process.waitFor(60, TimeUnit.SECONDS)).isTrue();
      assertThat(process.exitValue()).isZero();
      assertThat(sha256(output)).as("SHA-256 of the child's output").isEqualTo(expectedSha256);
    } finally {
      process.destroyForcibly().waitFor();
    }
  }

  static Stream<Arguments> checksums() throws IOException {
    return entries(CHECKSUMS).stream().map(entry -> Arguments.of(entry[1], entry[0]));
  }

  static Stream<Arguments> lineChecksums() throws IOException {
    return entries(LINE_CHECKSUMS).stream().map(entry -> Arguments.of(entry[1], entry[0]));
  }

  // Non-comment lines split on spaces: the SHA-256 and the file name come first.
  private static List<String[]> entries(Path file) throws IOException {
    return Files.readAllLines(file).stream()
        .filter(line -> !line.isBlank() && !line.startsWith("#"))
        .map(line -> line.split(" "))
        .toList();
  }

  private static String sha256(byte[] bytes) throws NoSuchAlgorithmException {
    return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
  }

  // The production child and its default limits.
  private IsolatedTextExtractor extractor() {
    return new IsolatedTextExtractor(
        new ExtractProperties(
            dataDir.resolve("extract"),
            DataSize.ofMegabytes(256),
            DataSize.ofMegabytes(4),
            Duration.ofSeconds(30)),
        50,
        10L * 1024 * 1024,
        TextExtractorMain.class.getName(),
        Path.of(System.getProperty("java.home")),
        handle -> {},
        step -> {});
  }
}
