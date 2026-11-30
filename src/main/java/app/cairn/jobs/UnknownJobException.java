package app.cairn.jobs;

/** Thrown when no job has the requested id. */
public final class UnknownJobException extends JobException {

  private static final long serialVersionUID = 1L;

  public UnknownJobException() {
    super("job not found");
  }
}
