package app.cairn.jobs;

import java.util.Objects;

/** Result of one {@link JobHandler#handle} call: success, or failure with an error code. */
public sealed interface JobOutcome {

  /** Returns the outcome for a job that finished its work. */
  static JobOutcome success() {
    return new Succeeded();
  }

  /** Returns the outcome for a failed attempt with the given code. */
  static JobOutcome failure(JobErrorCode code) {
    return new Failed(code);
  }

  /** The handler finished its work. */
  record Succeeded() implements JobOutcome {}

  /** The attempt failed; the code decides whether the job is retried. */
  record Failed(JobErrorCode code) implements JobOutcome {
    public Failed {
      Objects.requireNonNull(code, "code");
    }
  }
}
