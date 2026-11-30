package app.cairn.jobs;

/** Lifecycle state of a job. */
public enum JobStatus {
  QUEUED("queued"),
  RUNNING("running"),
  DONE("done"),
  FAILED("failed");

  private final String code;

  JobStatus(String code) {
    this.code = code;
  }

  /** Returns the value stored in {@code jobs.job.status} and shown by the API. */
  public String code() {
    return code;
  }

  /** Returns the status stored under the given code, or throws for an unknown code. */
  public static JobStatus fromCode(String code) {
    for (JobStatus status : values()) {
      if (status.code.equals(code)) {
        return status;
      }
    }
    throw new IllegalArgumentException("unknown job status code");
  }
}
