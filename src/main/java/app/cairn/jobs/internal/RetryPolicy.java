package app.cairn.jobs.internal;

import app.cairn.jobs.JobErrorCode;
import java.time.Duration;
import java.util.List;

/**
 * Decides what happens after a failed attempt: at most three attempts in total, waiting 30 seconds
 * and then 2 minutes between them, and no retry for codes a retry cannot fix (design section 8).
 */
public final class RetryPolicy {

  public static final int MAX_ATTEMPTS = 3;

  // Delay before attempt n + 1, indexed by n - 1.
  private static final List<Duration> DELAYS =
      List.of(Duration.ofSeconds(30), Duration.ofMinutes(2));

  /** What to do with a job after a failed attempt. */
  public sealed interface Decision {}

  /** Queue the job again after the delay. */
  public record Retry(Duration delay) implements Decision {}

  /** Stop and mark the job failed. */
  public record Fail() implements Decision {}

  /** Returns the decision after attempt number {@code attempt} (starting at 1) failed. */
  public Decision afterFailure(int attempt, JobErrorCode code) {
    if (attempt < 1) {
      throw new IllegalArgumentException("attempt starts at 1");
    }
    if (!code.retryable() || attempt >= MAX_ATTEMPTS) {
      return new Fail();
    }
    return new Retry(DELAYS.get(attempt - 1));
  }
}
