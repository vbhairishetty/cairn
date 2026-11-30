package app.cairn.jobs;

import java.util.UUID;

/**
 * Does the work for one job type (ADR 0003). The worker calls it on its own thread, outside any
 * transaction; the handler manages its own. Anything it throws, including an {@link Error}, counts
 * as a retryable {@link JobErrorCode#INTERNAL_ERROR}.
 *
 * <p>Each call runs under the worker's time limit ({@code cairn.jobs.handler-timeout}); past it the
 * thread is interrupted and the attempt counts as {@code internal_error}. That limit is only a
 * backstop: a handler must enforce its own, shorter parse timeout and report {@link
 * JobErrorCode#PARSE_TIMEOUT} (the extract card sets 30 seconds). A call that ignores the interrupt
 * may still be running when the retry starts, so a handler must be idempotent.
 */
public interface JobHandler {

  /** Returns the job type this handler runs. */
  JobType type();

  /** Runs one attempt for the document and returns its outcome. */
  JobOutcome handle(UUID documentId);
}
