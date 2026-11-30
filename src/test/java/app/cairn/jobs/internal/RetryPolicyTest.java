package app.cairn.jobs.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import app.cairn.jobs.JobErrorCode;
import app.cairn.jobs.internal.RetryPolicy.Decision;
import app.cairn.jobs.internal.RetryPolicy.Fail;
import app.cairn.jobs.internal.RetryPolicy.Retry;
import java.time.Duration;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

class RetryPolicyTest {

  private final RetryPolicy policy = new RetryPolicy();

  static Stream<Arguments> decisions() {
    return Stream.of(
        Arguments.of(1, JobErrorCode.INTERNAL_ERROR, new Retry(Duration.ofSeconds(30))),
        Arguments.of(2, JobErrorCode.INTERNAL_ERROR, new Retry(Duration.ofMinutes(2))),
        Arguments.of(3, JobErrorCode.INTERNAL_ERROR, new Fail()),
        Arguments.of(4, JobErrorCode.INTERNAL_ERROR, new Fail()),
        Arguments.of(1, JobErrorCode.NEEDS_OCR, new Fail()),
        Arguments.of(1, JobErrorCode.NOT_AN_SBC, new Fail()),
        Arguments.of(1, JobErrorCode.TOO_MANY_PAGES, new Fail()),
        Arguments.of(1, JobErrorCode.ENCRYPTED_PDF, new Fail()),
        Arguments.of(1, JobErrorCode.PARSE_TIMEOUT, new Fail()),
        Arguments.of(2, JobErrorCode.PARSE_TIMEOUT, new Fail()));
  }

  @ParameterizedTest(name = "attempt {0} failing with {1} gives {2}")
  @MethodSource("decisions")
  void decidesRetryOrFailFromTheAttemptAndCode(int attempt, JobErrorCode code, Decision expected) {
    Decision decision = policy.afterFailure(attempt, code);

    assertThat(decision).isEqualTo(expected);
  }

  @Test
  void attemptNumbersStartAtOne() {
    assertThatThrownBy(() -> policy.afterFailure(0, JobErrorCode.INTERNAL_ERROR))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void allowsThreeAttemptsInTotal() {
    assertThat(RetryPolicy.MAX_ATTEMPTS).isEqualTo(3);
  }
}
