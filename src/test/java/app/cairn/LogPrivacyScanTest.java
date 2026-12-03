package app.cairn;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class LogPrivacyScanTest {

  @Test
  void aGoldenTextIsReportedByFileAndIndexAndNeverByValue() {
    String value = LogPrivacyScan.documentValues().values().iterator().next();

    var found = LogPrivacyScan.offences("line " + value + " end");

    assertThat(found).contains("aetna-seattle-most-preventive-2026.golden.json source.text #0");
    assertThat(String.join(" ", found).contains(value)).isFalse();
  }

  @Test
  void everyGoldenFileInTheFixtureFolderIsScanned() {
    assertThat(LogPrivacyScan.goldenFiles())
        .extracting(path -> path.getFileName().toString())
        .containsExactly(
            "aetna-seattle-most-preventive-2026.golden.json",
            "kaiser-seattle-most-standard-2026.golden.json",
            "premera-standard-ppo-2026.golden.json");
  }

  @ParameterizedTest
  @CsvSource({
    "aetna-seattle-most-preventive-2026.golden.json",
    "kaiser-seattle-most-standard-2026.golden.json",
    "premera-standard-ppo-2026.golden.json"
  })
  void eachGoldenFileContributesAtLeastOneValue(String file) {
    assertThat(LogPrivacyScan.documentValues().keySet())
        .anySatisfy(name -> assertThat(name).startsWith(file + " source.text #"));
  }

  @Test
  void aPremeraSourceTextIsFlagged() {
    String premera =
        LogPrivacyScan.documentValues().get("premera-standard-ppo-2026.golden.json source.text #0");

    var found = LogPrivacyScan.offences("{\"message\":\"" + premera + "\"}");

    assertThat(found).contains("premera-standard-ppo-2026.golden.json source.text #0");
  }

  @Test
  void namesCarryOnlyTheFileAndTheIndex() {
    assertThat(LogPrivacyScan.documentValues().keySet())
        .allMatch(name -> name.matches("[a-z0-9-]+\\.golden\\.json source\\.text #[0-9]+"));
  }

  @Test
  void aGoldenFileWithNoSourceValuesFailsTheScanNamingOnlyTheFile(@TempDir Path dir)
      throws IOException {
    Path empty = Files.writeString(dir.resolve("synthetic-empty.golden.json"), "{\"plan\":{}}");

    assertThatThrownBy(() -> LogPrivacyScan.loadDocumentValues(List.of(empty)))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageEndingWith("synthetic-empty.golden.json");
  }

  @Test
  void printFormsAndProfileValuesAreReportedByName() {
    var found =
        LogPrivacyScan.offences(
            "Money[amount=1 " + LogPrivacyScan.PROFILE_VALUES.get("fake person"));

    assertThat(found)
        .containsExactlyInAnyOrder("record form Money[amount=", "profile value: fake person");
  }

  @Test
  void cleanTextHasNoOffences() {
    assertThat(LogPrivacyScan.offences("job done jobId=1 code=needs_ocr")).isEmpty();
  }

  @Test
  void userHomeInAJsonLogLineIsReportedByNameButNotInJvmWarnings() {
    String home = System.getProperty("user.home");

    assertThat(LogPrivacyScan.offences("{\"message\":\"at " + home + "\"}"))
        .contains("user home directory");
    assertThat(LogPrivacyScan.offences("WARNING: agent loaded from " + home)).isEmpty();
  }
}
