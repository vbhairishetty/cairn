package app.cairn.web.internal;

import static org.assertj.core.api.Assertions.assertThat;

import app.cairn.documents.DocumentKind;
import app.cairn.documents.DocumentStore;
import app.cairn.documents.RejectionReason;
import app.cairn.documents.StoreResult;
import app.cairn.documents.StoredDocument;
import app.cairn.documents.UploadLimits;
import app.cairn.jobs.JobQueue;
import app.cairn.jobs.JobRunningException;
import app.cairn.jobs.JobStatus;
import app.cairn.jobs.JobType;
import app.cairn.jobs.JobView;
import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

class DocumentUploadsTest {

  private static final UUID DOCUMENT = UUID.fromString("00000000-0000-0000-0000-0000000000d1");
  private static final UUID JOB = UUID.fromString("00000000-0000-0000-0000-0000000000a1");

  @Test
  void newDocumentIsEnqueuedAndNotRequeued() {
    RecordingJobQueue jobs = new RecordingJobQueue(JobStatus.QUEUED, false);
    DocumentUploads uploads = new DocumentUploads(storeReturning(stored(true)), jobs);

    DocumentUploads.Outcome outcome = uploads.upload(DocumentKind.SBC, empty());

    assertThat(outcome.jobId()).isEqualTo(JOB);
    assertThat(jobs.calls).containsExactly("enqueue");
  }

  @Test
  void existingDocumentWithAFailedJobIsRequeued() {
    RecordingJobQueue jobs = new RecordingJobQueue(JobStatus.FAILED, false);
    DocumentUploads uploads = new DocumentUploads(storeReturning(stored(false)), jobs);

    uploads.upload(DocumentKind.SBC, empty());

    assertThat(jobs.calls).containsExactly("enqueue", "status", "requeue");
  }

  @Test
  void existingDocumentWithADoneJobIsNotRequeued() {
    RecordingJobQueue jobs = new RecordingJobQueue(JobStatus.DONE, false);
    DocumentUploads uploads = new DocumentUploads(storeReturning(stored(false)), jobs);

    uploads.upload(DocumentKind.SBC, empty());

    assertThat(jobs.calls).containsExactly("enqueue", "status");
  }

  @Test
  void failedJobThatAnotherUploadAlreadyRestartedStillReturnsItsId() {
    RecordingJobQueue jobs = new RecordingJobQueue(JobStatus.FAILED, true);
    DocumentUploads uploads = new DocumentUploads(storeReturning(stored(false)), jobs);

    DocumentUploads.Outcome outcome = uploads.upload(DocumentKind.SBC, empty());

    assertThat(outcome.jobId()).isEqualTo(JOB);
    assertThat(jobs.calls).containsExactly("enqueue", "status", "requeue");
  }

  @ParameterizedTest
  @EnumSource(
      value = DocumentKind.class,
      names = {"DENTAL", "VISION", "BROCHURE"})
  void newNonSbcDocumentGetsNoJob(DocumentKind kind) {
    RecordingJobQueue jobs = new RecordingJobQueue(JobStatus.FAILED, false);
    DocumentUploads uploads = new DocumentUploads(storeReturning(stored(kind, true)), jobs);

    DocumentUploads.Outcome outcome = uploads.upload(kind, empty());

    assertThat(outcome.jobId()).isNull();
    assertThat(outcome.result()).isEqualTo(stored(kind, true));
    assertThat(jobs.calls).isEmpty();
  }

  @ParameterizedTest
  @EnumSource(
      value = DocumentKind.class,
      names = {"DENTAL", "VISION", "BROCHURE"})
  void sameNonSbcFileAgainGetsNoJobAndRequeuesNothing(DocumentKind kind) {
    RecordingJobQueue jobs = new RecordingJobQueue(JobStatus.FAILED, false);
    DocumentUploads uploads = new DocumentUploads(storeReturning(stored(kind, false)), jobs);

    DocumentUploads.Outcome outcome = uploads.upload(kind, empty());

    assertThat(outcome.jobId()).isNull();
    assertThat(jobs.calls).isEmpty();
  }

  @Test
  void kindConflictQueuesNothing() {
    RecordingJobQueue jobs = new RecordingJobQueue(JobStatus.QUEUED, false);
    StoreResult conflict = new StoreResult.KindConflict(DOCUMENT);
    DocumentUploads uploads = new DocumentUploads(storeReturning(conflict), jobs);

    DocumentUploads.Outcome outcome = uploads.upload(DocumentKind.DENTAL, empty());

    assertThat(outcome.jobId()).isNull();
    assertThat(jobs.calls).isEmpty();
  }

  @Test
  void rejectedUploadQueuesNothing() {
    RecordingJobQueue jobs = new RecordingJobQueue(JobStatus.QUEUED, false);
    StoreResult rejected = new StoreResult.Rejected(RejectionReason.TOO_MANY_PAGES);
    DocumentUploads uploads = new DocumentUploads(storeReturning(rejected), jobs);

    DocumentUploads.Outcome outcome = uploads.upload(DocumentKind.SBC, empty());

    assertThat(outcome.result()).isEqualTo(rejected);
    assertThat(outcome.jobId()).isNull();
    assertThat(jobs.calls).isEmpty();
  }

  private static StoreResult stored(boolean created) {
    return stored(DocumentKind.SBC, created);
  }

  private static StoreResult stored(DocumentKind kind, boolean created) {
    return new StoreResult.Stored(
        new StoredDocument(DOCUMENT, kind, "a".repeat(64), 10, 1, created));
  }

  private static InputStream empty() {
    return new ByteArrayInputStream(new byte[0]);
  }

  private static DocumentStore storeReturning(StoreResult result) {
    return new DocumentStore() {
      @Override
      public StoreResult store(DocumentKind kind, InputStream pdf) {
        return result;
      }

      @Override
      public Optional<StoredDocument> find(UUID documentId) {
        throw new UnsupportedOperationException();
      }

      @Override
      public Optional<InputStream> open(UUID documentId) {
        throw new UnsupportedOperationException();
      }

      @Override
      public UploadLimits limits() {
        throw new UnsupportedOperationException();
      }
    };
  }

  /** Records the calls the use case makes; the job is always {@link #JOB}. */
  private static final class RecordingJobQueue implements JobQueue {
    private final List<String> calls = new ArrayList<>();
    private final JobStatus status;
    private final boolean requeueFindsItRunning;

    RecordingJobQueue(JobStatus status, boolean requeueFindsItRunning) {
      this.status = status;
      this.requeueFindsItRunning = requeueFindsItRunning;
    }

    @Override
    public UUID enqueue(JobType type, UUID documentId) {
      calls.add("enqueue");
      return JOB;
    }

    @Override
    public void requeue(UUID jobId) {
      calls.add("requeue");
      if (requeueFindsItRunning) {
        throw new JobRunningException();
      }
    }

    @Override
    public Optional<JobView> status(UUID jobId) {
      calls.add("status");
      return Optional.of(new JobView(JOB, JobType.EXTRACT, DOCUMENT, status, 1, null));
    }

    @Override
    public void pause() {
      throw new UnsupportedOperationException();
    }

    @Override
    public void resume() {
      throw new UnsupportedOperationException();
    }

    @Override
    public boolean awaitIdle(Duration timeout) {
      throw new UnsupportedOperationException();
    }
  }
}
