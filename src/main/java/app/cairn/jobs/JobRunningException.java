package app.cairn.jobs;

/** Thrown when an operation is refused because the job is running. */
public final class JobRunningException extends JobException {

  private static final long serialVersionUID = 1L;

  public JobRunningException() {
    super("job is running");
  }
}
