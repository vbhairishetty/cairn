package app.cairn.web.internal;

import app.cairn.jobs.JobErrorCode;
import app.cairn.jobs.JobView;
import java.util.UUID;

/** JSON body of {@code GET /api/v1/jobs/{id}}. {@code errorCode} is null when none. */
record JobStatusResponse(
    UUID id, String type, UUID documentId, String status, int attempts, String errorCode) {

  static JobStatusResponse from(JobView view) {
    JobErrorCode code = view.lastErrorCode();
    return new JobStatusResponse(
        view.id(),
        view.type().code(),
        view.documentId(),
        view.status().code(),
        view.attempts(),
        code == null ? null : code.code());
  }
}
