package app.cairn;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class LogPrivacyScanTest {

  @Test
  void aGoldenTextIsReportedByIndexAndNeverByValue() {
    String value = LogPrivacyScan.documentValues().values().iterator().next();

    var found = LogPrivacyScan.offences("line " + value + " end");

    assertThat(found).containsExactly("golden source.text #0");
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
