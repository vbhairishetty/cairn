package app.cairn.jobs;

import java.util.UUID;

/**
 * Does the work for one job type (ADR 0003). The worker calls it outside any transaction; the
 * handler manages its own. Any exception counts as a retryable {@link JobErrorCode#INTERNAL_ERROR}.
 */
public interface JobHandler {

  /** Returns the job type this handler runs. */
  JobType type();

  /** Runs one attempt for the document and returns its outcome. */
  JobOutcome handle(UUID documentId);
}
