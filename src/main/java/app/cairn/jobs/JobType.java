package app.cairn.jobs;

/** Kinds of background job. Each kind has one {@link JobHandler}. */
public enum JobType {
  EXTRACT("extract");

  private final String code;

  JobType(String code) {
    this.code = code;
  }

  /** Returns the value stored in {@code jobs.job.type}. */
  public String code() {
    return code;
  }

  /** Returns the type stored under the given code, or throws for an unknown code. */
  public static JobType fromCode(String code) {
    for (JobType type : values()) {
      if (type.code.equals(code)) {
        return type;
      }
    }
    throw new IllegalArgumentException("unknown job type code");
  }
}
