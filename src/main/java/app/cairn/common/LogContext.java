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

  private final String previousJobId;
  private final String previousDocumentId;

  private LogContext(String previousJobId, String previousDocumentId) {
    this.previousJobId = previousJobId;
    this.previousDocumentId = previousDocumentId;
  }

  /** Sets the {@code jobId} and {@code documentId} log keys until the returned context closes. */
  public static LogContext forJob(UUID jobId, UUID documentId) {
    Objects.requireNonNull(jobId, "jobId must not be null");
    Objects.requireNonNull(documentId, "documentId must not be null");
    LogContext context = new LogContext(MDC.get(JOB_ID), MDC.get(DOCUMENT_ID));
    MDC.put(JOB_ID, jobId.toString());
    MDC.put(DOCUMENT_ID, documentId.toString());
    return context;
  }

  /** Restores the values from before this context, or removes the keys when there were none. */
  @Override
  public void close() {
    restore(JOB_ID, previousJobId);
    restore(DOCUMENT_ID, previousDocumentId);
  }

  private static void restore(String key, String previous) {
    if (previous == null) {
      MDC.remove(key);
    } else {
      MDC.put(key, previous);
    }
  }
}
