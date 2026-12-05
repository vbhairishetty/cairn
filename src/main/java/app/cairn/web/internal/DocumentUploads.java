package app.cairn.web.internal;

import app.cairn.documents.DocumentKind;
import app.cairn.documents.DocumentStore;
import app.cairn.documents.StoreResult;
import app.cairn.documents.StoredDocument;
import app.cairn.jobs.JobQueue;
import app.cairn.jobs.JobRunningException;
import app.cairn.jobs.JobStatus;
import app.cairn.jobs.JobType;
import java.io.InputStream;
import java.util.UUID;
import org.springframework.stereotype.Service;

/**
 * The upload use case (design section 4): store the file, then make sure an SBC has an extraction
 * job. Enqueue is idempotent, so a crash between the two calls is fixed by uploading again.
 */
@Service
class DocumentUploads {

  private final DocumentStore documents;
  private final JobQueue jobs;

  DocumentUploads(DocumentStore documents, JobQueue jobs) {
    this.documents = documents;
    this.jobs = jobs;
  }

  /** Outcome of an upload: the store result and, for a stored SBC, its job (else null). */
  record Outcome(StoreResult result, UUID jobId) {}

  Outcome upload(DocumentKind kind, InputStream pdf) {
    StoreResult result = documents.store(kind, pdf);
    if (!(result instanceof StoreResult.Stored stored)) {
      return new Outcome(result, null);
    }
    StoredDocument document = stored.document();
    if (document.kind() != DocumentKind.SBC) {
      // Dental, vision and brochure files are kept for manual entry; only an SBC can be extracted.
      return new Outcome(result, null);
    }
    UUID jobId = jobs.enqueue(JobType.EXTRACT, document.id());
    if (!document.created()) {
      requeueIfFailed(jobId);
    }
    return new Outcome(result, jobId);
  }

  private void requeueIfFailed(UUID jobId) {
    boolean failed = jobs.status(jobId).map(job -> job.status() == JobStatus.FAILED).orElse(false);
    if (failed) {
      try {
        jobs.requeue(jobId);
      } catch (JobRunningException e) {
        // Another upload re-queued it and the worker already took it; nothing left to do.
      }
    }
  }
}
