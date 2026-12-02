package app.cairn.fixtures;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/**
 * TM-17: the fixture fetch script against a temporary copy of the repository layout. A stub curl
 * first on PATH copies a local file, so no test reaches the network.
 */
class FetchSbcFixturesScriptTest {

  private static final Path REAL_MANIFEST = Path.of("src/test/resources/fixtures/sbc/MANIFEST");
  private static final Path REAL_SCRIPT = Path.of("scripts/fixtures/fetch-sbc-fixtures.sh");
  private static final String BODY = "synthetic stub body";
  private static final String GOOD_URL = "https://example.test/files/a.pdf";

  @TempDir Path repo;

  private Path pdfDir;
  private Path manifest;

  @BeforeEach
  void layout() throws IOException {
    Path script = repo.resolve("scripts/fixtures/fetch-sbc-fixtures.sh");
    Files.createDirectories(script.getParent());
    Files.copy(REAL_SCRIPT, script);
    Files.setPosixFilePermissions(script, PosixFilePermissions.fromString("rwxr-xr-x"));
    Path sbc = repo.resolve("src/test/resources/fixtures/sbc");
    Files.createDirectories(sbc);
    manifest = sbc.resolve("MANIFEST");
    pdfDir = sbc.resolve("pdf");
    Path bin = repo.resolve("bin");
    Files.createDirectories(bin);
    Path curl = bin.resolve("curl");
    Files.writeString(
        curl,
        """
        #!/usr/bin/env bash
        out=""
        for arg in "$@"; do printf '%s\\n' "$arg" >> "$STUB_CURL_ARGS"; done
        while [ $# -gt 0 ]; do
          if [ "$1" = "--output" ]; then out="$2"; shift; fi
          shift
        done
        cp "$STUB_CURL_SOURCE" "$out"
        """);
    Files.setPosixFilePermissions(curl, PosixFilePermissions.fromString("rwxr-xr-x"));
    Files.writeString(repo.resolve("stub-body.bin"), BODY);
  }

  @Test
  void realManifestListsKaiserAetnaAndPremera() throws IOException {
    List<String> entries =
        Files.readAllLines(REAL_MANIFEST).stream()
            .filter(line -> !line.isBlank() && !line.startsWith("#"))
            .toList();

    assertThat(entries)
        .containsExactly(
            "cacff9d7d4ae49c5ed12521655cfabd0b6e6293a1745f3a347c38968a6efe6a2 "
                + "kaiser-seattle-most-standard-2026.pdf "
                + "https://www.seattle.gov/documents/Departments/HumanResources/Benefits/Kaiser/"
                + "2026_SBC_Most_Standard.pdf",
            "76fafe6a8e4d455e616ad4bd2bfce1b53558be037df9e56c8d889eb57c723291 "
                + "aetna-seattle-most-preventive-2026.pdf "
                + "https://www.seattle.gov/documents/Departments/HumanResources/Benefits/Aetna/"
                + "2026_MOST_Preventive_SBC.pdf",
            "51e1704958c19fd43ee1f36916ab08989fa4185d0659c2918e6ffa4036cf57ed "
                + "premera-standard-ppo-2026.pdf "
                + "https://www.premera.com/documents/053632_2026.pdf");
  }

  @Test
  void matchingHashIsDownloadedAndReportedOk() throws Exception {
    Files.writeString(manifest, "# c\n" + line(sha(BODY), "a.pdf", GOOD_URL) + "\n");

    Result result = run();

    assertThat(result.exit()).isZero();
    assertThat(result.out()).contains("OK a.pdf");
    assertThat(pdfDir.resolve("a.pdf")).exists();
  }

  @Test
  void lastLineWithoutNewlineIsStillRead() throws Exception {
    Files.writeString(manifest, line(sha(BODY), "a.pdf", GOOD_URL));

    Result result = run();

    assertThat(result.exit()).isZero();
    assertThat(result.out()).contains("OK a.pdf");
  }

  @Test
  void wrongHashFailsWithExitOneAndLeavesNoFile() throws Exception {
    Files.writeString(manifest, line("0".repeat(64), "a.pdf", GOOD_URL) + "\n");

    Result result = run();

    assertThat(result.exit()).isEqualTo(1);
    assertThat(result.err()).contains("SHA-256 mismatch");
    assertThat(leftovers()).isEmpty();
  }

  @Test
  void existingFileWithWrongHashIsRemovedAndFails() throws Exception {
    Files.createDirectories(pdfDir);
    Files.writeString(pdfDir.resolve("a.pdf"), "tampered synthetic content");
    Files.writeString(manifest, line(sha(BODY), "a.pdf", GOOD_URL) + "\n");

    Result result = run();

    assertThat(result.exit()).isEqualTo(1);
    assertThat(result.err()).contains("SHA-256 mismatch");
    assertThat(leftovers()).isEmpty();
  }

  @Test
  void curlIsCalledWithCurlrcIgnoredHttpsOnlySizeCapAndNoRedirects() throws Exception {
    Files.writeString(manifest, line(sha(BODY), "a.pdf", GOOD_URL) + "\n");

    Result result = run();

    List<String> args = Files.readAllLines(repo.resolve("curl-args.txt"));
    assertThat(result.exit()).isZero();
    assertThat(args.getFirst()).isEqualTo("-q");
    assertThat(args).containsSequence("--proto", "=https");
    assertThat(args).containsSequence("--max-filesize", "10485760");
    assertThat(args).contains("--max-time");
    assertThat(redirectFlags(args)).isEmpty();
    assertThat(args.getLast()).isEqualTo(GOOD_URL);
  }

  @ParameterizedTest(name = "mutant {0} is seen as a redirect flag")
  @CsvSource({"-L", "-fsSL", "--location", "--location-trusted"})
  void redirectFlagInAnySpellingIsRejected(String flag) throws Exception {
    Path script = repo.resolve("scripts/fixtures/fetch-sbc-fixtures.sh");
    String original = Files.readString(script);
    assertThat(original).contains("curl -q --fail");
    Files.writeString(script, original.replace("curl -q --fail", "curl -q " + flag + " --fail"));
    Files.writeString(manifest, line(sha(BODY), "a.pdf", GOOD_URL) + "\n");

    run();

    assertThat(redirectFlags(Files.readAllLines(repo.resolve("curl-args.txt")))).isNotEmpty();
  }

  // Any long option starting with --location, or any short-option group that contains L.
  private static List<String> redirectFlags(List<String> args) {
    return args.stream()
        .filter(
            arg -> arg.startsWith("--location") || (arg.matches("-[^-].*") && arg.contains("L")))
        .toList();
  }

  @ParameterizedTest(name = "name {0} is rejected")
  @CsvSource({"../evil.pdf", "sub/evil.pdf", "UPPER.pdf", "a.txt"})
  void unsafeNameFailsWithExitTwoAndLeavesNoFile(String name) throws Exception {
    Files.writeString(manifest, line(sha(BODY), name, GOOD_URL) + "\n");

    Result result = run();

    assertThat(result.exit()).isEqualTo(2);
    assertThat(result.err()).contains("malformed MANIFEST line");
    assertThat(leftovers()).isEmpty();
    assertThat(repo.resolve("src/test/resources/fixtures/sbc/evil.pdf")).doesNotExist();
  }

  @Test
  void httpUrlFailsWithExitTwoAndLeavesNoFile() throws Exception {
    Files.writeString(manifest, line(sha(BODY), "a.pdf", "http://example.test/files/a.pdf") + "\n");

    Result result = run();

    assertThat(result.exit()).isEqualTo(2);
    assertThat(result.err()).contains("malformed MANIFEST line");
    assertThat(leftovers()).isEmpty();
  }

  @Test
  void emptyManifestFailsWithExitTwoAndLeavesNoFile() throws Exception {
    Files.writeString(manifest, "# only a comment\n\n");

    Result result = run();

    assertThat(result.exit()).isEqualTo(2);
    assertThat(result.err()).contains("no fixtures listed");
    assertThat(leftovers()).isEmpty();
  }

  private List<Path> leftovers() throws IOException {
    if (!Files.exists(pdfDir)) {
      return List.of();
    }
    try (Stream<Path> files = Files.list(pdfDir)) {
      return files.toList();
    }
  }

  private static String line(String sha, String name, String url) {
    return sha + " " + name + " " + url;
  }

  private static String sha(String text) throws Exception {
    return HexFormat.of()
        .formatHex(
            MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8)));
  }

  record Result(int exit, String out, String err) {}

  private Result run() throws Exception {
    ProcessBuilder builder =
        new ProcessBuilder(repo.resolve("scripts/fixtures/fetch-sbc-fixtures.sh").toString())
            .directory(repo.toFile());
    builder.environment().put("PATH", repo.resolve("bin") + ":" + System.getenv("PATH"));
    builder.environment().put("STUB_CURL_SOURCE", repo.resolve("stub-body.bin").toString());
    builder.environment().put("STUB_CURL_ARGS", repo.resolve("curl-args.txt").toString());
    Path out = repo.resolve("out.txt");
    Path err = repo.resolve("err.txt");
    builder.redirectOutput(out.toFile()).redirectError(err.toFile());
    Process process = builder.start();
    assertThat(process.waitFor(60, TimeUnit.SECONDS)).isTrue();
    return new Result(process.exitValue(), Files.readString(out), Files.readString(err));
  }
}
