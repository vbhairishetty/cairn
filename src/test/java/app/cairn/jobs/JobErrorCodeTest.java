package app.cairn.jobs;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Arrays;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

class JobErrorCodeTest {

  @Test
  void decompressionLimitIsStoredUnderItsUploadNameAndIsNotRetried() {
    JobErrorCode code = JobErrorCode.fromCode("decompression_limit");

    assertThat(code).isEqualTo(JobErrorCode.DECOMPRESSION_LIMIT);
    assertThat(code.code()).isEqualTo("decompression_limit");
    assertThat(code.retryable()).isFalse();
  }

  @Test
  void internalErrorIsTheOnlyRetryableCode() {
    assertThat(Arrays.stream(JobErrorCode.values()).filter(JobErrorCode::retryable))
        .containsExactly(JobErrorCode.INTERNAL_ERROR);
  }

  @Test
  void everyCodeIsOneOfTheDesignList() {
    assertThat(Arrays.stream(JobErrorCode.values()).map(JobErrorCode::code))
        .containsExactlyInAnyOrder(
            "needs_ocr",
            "not_an_sbc",
            "too_many_pages",
            "encrypted_pdf",
            "parse_timeout",
            "decompression_limit",
            "internal_error");
  }

  @ParameterizedTest
  @EnumSource(JobErrorCode.class)
  void everyCodeReadsBackFromItsStoredValue(JobErrorCode code) {
    assertThat(JobErrorCode.fromCode(code.code())).isEqualTo(code);
  }

  @Test
  void unknownCodeIsRefusedWithoutEchoingIt() {
    assertThatThrownBy(() -> JobErrorCode.fromCode("PDF said: fake text"))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageNotContaining("fake text");
  }
}
