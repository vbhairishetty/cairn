package app.cairn.common;

import java.util.Objects;
import java.util.UUID;
import org.slf4j.MDC;

/**
 * Puts a job id and a document id on every log line written inside a try-with-resources block. Only
 * ids go here, never values.
 */
public final class LogContext implements AutoCloseable {

  public static final String JOB_ID = "jobId";
  public static final String DOCUMENT_ID = "documentId";

  private LogContext() {}

  /** Sets the {@code jobId} and {@code documentId} log keys until the returned context closes. */
  public static LogContext forJob(UUID jobId, UUID documentId) {
    Objects.requireNonNull(jobId, "jobId must not be null");
    Objects.requireNonNull(documentId, "documentId must not be null");
    MDC.put(JOB_ID, jobId.toString());
    MDC.put(DOCUMENT_ID, documentId.toString());
    return new LogContext();
  }

  /** Removes both keys. */
  @Override
  public void close() {
    MDC.remove(JOB_ID);
    MDC.remove(DOCUMENT_ID);
  }
}
