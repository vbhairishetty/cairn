package app.cairn.jobs;

import java.util.UUID;

/**
 * Does the work for one job type (ADR 0003). The worker calls it on its own thread, outside any
 * transaction; the handler manages its own. Anything it throws, including an {@link Error}, counts
 * as a retryable {@link JobErrorCode#INTERNAL_ERROR}.
 *
 * <p>Each call runs under the worker's time limit ({@code cairn.jobs.handler-timeout}); past it the
 * thread is interrupted and the job fails with {@link JobErrorCode#PARSE_TIMEOUT}, without a retry.
 * That limit is only a backstop: a handler must enforce its own, shorter parse timeout (the extract
 * card sets 30 seconds). A call that ignores the interrupt keeps running, and while {@code
 * cairn.jobs.max-stuck-handlers} such calls run the worker claims nothing. Because a stopped or
 * timed-out call may still be running when the job runs again, a handler must be safe to run
 * concurrently with itself for the same document.
 */
public interface JobHandler {

  /** Returns the job type this handler runs. */
  JobType type();

  /** Runs one attempt for the document and returns its outcome. */
  JobOutcome handle(UUID documentId);
}
