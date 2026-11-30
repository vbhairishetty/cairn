package app.cairn.jobs;

import java.util.Objects;
import java.util.UUID;

/**
 * Read-only snapshot of a job.
 *
 * @param lastErrorCode the code of the last failed attempt, or null when no attempt has failed
 */
public record JobView(
    UUID id,
    JobType type,
    UUID documentId,
    JobStatus status,
    int attempts,
    JobErrorCode lastErrorCode) {

  public JobView {
    Objects.requireNonNull(id, "id");
    Objects.requireNonNull(type, "type");
    Objects.requireNonNull(documentId, "documentId");
    Objects.requireNonNull(status, "status");
  }
}
