package app.cairn.jobs.internal;

import app.cairn.jobs.JobException;

/** Thrown when enqueue neither inserts a job nor finds the one it conflicted with. */
public final class EnqueueConflictException extends JobException {

  private static final long serialVersionUID = 1L;

  public EnqueueConflictException() {
    super("job could not be enqueued");
  }
}
