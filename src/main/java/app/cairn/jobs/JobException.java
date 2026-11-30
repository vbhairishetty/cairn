package app.cairn.jobs;

/** Base type for errors raised by the jobs module. Messages carry no document data. */
public abstract class JobException extends RuntimeException {

  private static final long serialVersionUID = 1L;

  protected JobException(String message) {
    super(message);
  }
}
