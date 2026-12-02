package app.cairn.jobs.internal;

import static app.cairn.jobs.internal.JobsTestConfiguration.START;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import app.cairn.jobs.JobErrorCode;
import app.cairn.jobs.JobOutcome;
import app.cairn.jobs.JobQueue;
import app.cairn.jobs.JobRunningException;
import app.cairn.jobs.JobStatus;
import app.cairn.jobs.JobType;
import app.cairn.jobs.JobView;
import app.cairn.jobs.UnknownJobException;
import java.time.Duration;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.simple.JdbcClient;

@JobsIntegrationTest
@ExtendWith(OutputCaptureExtension.class)
class JobQueueIT {

  // Synthetic text standing in for document content inside an exception message.
  private static final String SECRET = "ZZ-FAKE-MEMBER-0000 copay text";

  @Autowired private JobQueue jobs;
  @Autowired private JobWorker worker;
  @Autowired private JobRepository repository;
  @Autowired private ScriptedJobHandler handler;
  @Autowired private MutableClock clock;
  @Autowired private JdbcClient jdbc;

  private final UUID documentId = UUID.randomUUID();

  @BeforeEach
  void cleanQueue() {
    jdbc.sql("delete from jobs.job").update();
    handler.reset();
    clock.set(START);
    jobs.resume();
  }

  @Test
  void enqueueTwiceReturnsTheSameIdAndKeepsOneRow() {
    UUID first = jobs.enqueue(JobType.EXTRACT, documentId);

    UUID second = jobs.enqueue(JobType.EXTRACT, documentId);

    assertThat(second).isEqualTo(first);
    assertThat(rowCount()).isEqualTo(1);
  }

  @Test
  void concurrentEnqueueOfTheSamePairEndsWithOneRow() throws Exception {
    CountDownLatch start = new CountDownLatch(1);
    ExecutorService pool = Executors.newFixedThreadPool(2);
    Future<UUID> a = pool.submit(() -> enqueueAfter(start));
    Future<UUID> b = pool.submit(() -> enqueueAfter(start));

    start.countDown();
    UUID idA = a.get(10, TimeUnit.SECONDS);
    UUID idB = b.get(10, TimeUnit.SECONDS);
    pool.shutdown();

    assertThat(idA).isEqualTo(idB);
    assertThat(rowCount()).isEqualTo(1);
  }

  @Test
  void newJobIsQueuedWithNoAttemptsAndNoError() {
    UUID id = jobs.enqueue(JobType.EXTRACT, documentId);

    JobView view = jobs.status(id).orElseThrow();

    assertThat(view)
        .isEqualTo(new JobView(id, JobType.EXTRACT, documentId, JobStatus.QUEUED, 0, null));
  }

  @Test
  void pollClaimsTheDueJobAndRunsItsHandlerWhileHoldingTheLease() {
    UUID id = jobs.enqueue(JobType.EXTRACT, documentId);
    AtomicReference<JobRow> duringHandle = new AtomicReference<>();
    handler.willDo(doc -> {
      duringHandle.set(row(id));
      return JobOutcome.success();
    });

    boolean worked = worker.pollOnce();

    assertThat(worked).isTrue();
    assertThat(handler.calls(documentId)).isEqualTo(1);
    assertThat(duringHandle.get().status()).isEqualTo("running");
    assertThat(duringHandle.get().attempts()).isEqualTo(1);
    assertThat(duringHandle.get().lockedAt()).isEqualTo(START);
    assertThat(duringHandle.get().lockedBy()).startsWith("worker-");
  }

  @Test
  void pollWithNoDueJobDoesNothing() {
    boolean worked = worker.pollOnce();

    assertThat(worked).isFalse();
  }

  @Test
  void successMarksTheJobDoneAndClearsTheLease() {
    UUID id = jobs.enqueue(JobType.EXTRACT, documentId);

    worker.pollOnce();

    assertThat(jobs.status(id).orElseThrow())
        .isEqualTo(new JobView(id, JobType.EXTRACT, documentId, JobStatus.DONE, 1, null));
    assertThat(row(id).lockedAt()).isNull();
    assertThat(row(id).lockedBy()).isNull();
  }

  @ParameterizedTest
  @EnumSource(
      value = JobErrorCode.class,
      names = {"NEEDS_OCR", "NOT_AN_SBC", "TOO_MANY_PAGES", "ENCRYPTED_PDF", "PARSE_TIMEOUT"})
  void nonRetryableFailureFailsTheJobAfterOneAttempt(JobErrorCode code) {
    UUID id = jobs.enqueue(JobType.EXTRACT, documentId);
    handler.willReturn(JobOutcome.failure(code));
    worker.pollOnce();
    clock.advance(Duration.ofHours(1));

    boolean workedAgain = worker.pollOnce();

    assertThat(workedAgain).isFalse();
    assertThat(handler.calls(documentId)).isEqualTo(1);
    assertThat(jobs.status(id).orElseThrow())
        .isEqualTo(new JobView(id, JobType.EXTRACT, documentId, JobStatus.FAILED, 1, code));
    assertThat(row(id).lockedAt()).isNull();
  }

  @Test
  void decompressionLimitIsStoredAndNotRetried() {
    UUID id = jobs.enqueue(JobType.EXTRACT, documentId);
    handler.willReturn(JobOutcome.failure(JobErrorCode.DECOMPRESSION_LIMIT));
    worker.pollOnce();
    clock.advance(Duration.ofHours(1));

    boolean workedAgain = worker.pollOnce();

    assertThat(workedAgain).isFalse();
    assertThat(handler.calls(documentId)).isEqualTo(1);
    assertThat(row(id).lastErrorCode()).isEqualTo("decompression_limit");
    assertThat(jobs.status(id).orElseThrow())
        .isEqualTo(
            new JobView(
                id,
                JobType.EXTRACT,
                documentId,
                JobStatus.FAILED,
                1,
                JobErrorCode.DECOMPRESSION_LIMIT));
  }

  @Test
  void unknownErrorCodeIsRejected() {
    UUID id = jobs.enqueue(JobType.EXTRACT, documentId);

    assertThatThrownBy(() ->
            jdbc.sql("update jobs.job set last_error_code = 'out_of_memory' where id = :id")
                .param("id", id)
                .update())
        .isInstanceOf(DataIntegrityViolationException.class)
        .hasMessageContaining("job_last_error_code_check");
    assertThat(row(id).lastErrorCode()).isNull();
  }

  @Test
  void firstExceptionRequeuesTheJobThirtySecondsLater() {
    UUID id = jobs.enqueue(JobType.EXTRACT, documentId);
    handler.willThrow(new IllegalStateException("boom"));

    worker.pollOnce();

    assertThat(jobs.status(id).orElseThrow())
        .isEqualTo(
            new JobView(
                id, JobType.EXTRACT, documentId, JobStatus.QUEUED, 1, JobErrorCode.INTERNAL_ERROR));
    assertThat(row(id).nextRunAt()).isEqualTo(START.plusSeconds(30));
    assertThat(row(id).lockedAt()).isNull();
    assertThat(row(id).lockedBy()).isNull();
  }

  @Test
  void retryIsNotClaimedBeforeItsDelayPasses() {
    jobs.enqueue(JobType.EXTRACT, documentId);
    handler.willThrow(new IllegalStateException("boom"));
    worker.pollOnce();
    clock.advance(Duration.ofSeconds(29));

    boolean worked = worker.pollOnce();

    assertThat(worked).isFalse();
    assertThat(handler.calls(documentId)).isEqualTo(1);
  }

  @Test
  void secondExceptionRequeuesTheJobTwoMinutesLater() {
    UUID id = jobs.enqueue(JobType.EXTRACT, documentId);
    handler.willThrow(new IllegalStateException("boom"));
    worker.pollOnce();
    clock.advance(Duration.ofSeconds(30));

    worker.pollOnce();

    assertThat(jobs.status(id).orElseThrow().attempts()).isEqualTo(2);
    assertThat(jobs.status(id).orElseThrow().status()).isEqualTo(JobStatus.QUEUED);
    assertThat(row(id).nextRunAt()).isEqualTo(START.plusSeconds(30).plus(Duration.ofMinutes(2)));
  }

  @Test
  void thirdExceptionFailsTheJob() {
    UUID id = jobs.enqueue(JobType.EXTRACT, documentId);
    handler.willThrow(new IllegalStateException("boom"));
    worker.pollOnce();
    clock.advance(Duration.ofSeconds(30));
    worker.pollOnce();
    clock.advance(Duration.ofMinutes(2));

    worker.pollOnce();
    clock.advance(Duration.ofHours(1));
    boolean workedAgain = worker.pollOnce();

    assertThat(workedAgain).isFalse();
    assertThat(handler.calls(documentId)).isEqualTo(3);
    assertThat(jobs.status(id).orElseThrow())
        .isEqualTo(
            new JobView(
                id, JobType.EXTRACT, documentId, JobStatus.FAILED, 3, JobErrorCode.INTERNAL_ERROR));
  }

  @Test
  void successAfterARetryClearsTheErrorCode() {
    UUID id = jobs.enqueue(JobType.EXTRACT, documentId);
    handler.willThrow(new IllegalStateException("boom"));
    worker.pollOnce();
    handler.willReturn(JobOutcome.success());
    clock.advance(Duration.ofSeconds(30));

    worker.pollOnce();

    assertThat(jobs.status(id).orElseThrow())
        .isEqualTo(new JobView(id, JobType.EXTRACT, documentId, JobStatus.DONE, 2, null));
  }

  @Test
  void internalErrorOutcomeIsRetriedLikeAnException() {
    UUID id = jobs.enqueue(JobType.EXTRACT, documentId);
    handler.willReturn(JobOutcome.failure(JobErrorCode.INTERNAL_ERROR));

    worker.pollOnce();

    assertThat(jobs.status(id).orElseThrow().status()).isEqualTo(JobStatus.QUEUED);
    assertThat(row(id).nextRunAt()).isEqualTo(START.plusSeconds(30));
  }

  @Test
  void nullOutcomeIsTreatedAsInternalError() {
    UUID id = jobs.enqueue(JobType.EXTRACT, documentId);
    handler.willDo(doc -> null);

    worker.pollOnce();

    assertThat(jobs.status(id).orElseThrow())
        .isEqualTo(
            new JobView(
                id, JobType.EXTRACT, documentId, JobStatus.QUEUED, 1, JobErrorCode.INTERNAL_ERROR));
  }

  @Test
  void exceptionMessageIsNeverStoredOrLogged(CapturedOutput output) {
    UUID id = jobs.enqueue(JobType.EXTRACT, documentId);
    handler.willThrow(new IllegalStateException(SECRET));

    worker.pollOnce();

    String storedRow =
        jdbc.sql("select row_to_json(j)::text from jobs.job j where id = :id")
            .param("id", id)
            .query(String.class)
            .single();
    assertThat(storedRow).doesNotContain("ZZ-FAKE").contains("internal_error");
    assertThat(output.getAll()).doesNotContain("ZZ-FAKE").contains(id.toString());
  }

  @Test
  void errorThrownByHandlerRequeuesWithInternalError() {
    UUID id = jobs.enqueue(JobType.EXTRACT, documentId);
    handler.willDo(doc -> {
      throw new StackOverflowError();
    });

    boolean worked = worker.pollOnce();

    assertThat(worked).isTrue();
    assertThat(jobs.status(id).orElseThrow())
        .isEqualTo(
            new JobView(
                id, JobType.EXTRACT, documentId, JobStatus.QUEUED, 1, JobErrorCode.INTERNAL_ERROR));
    assertThat(row(id).lockedAt()).isNull();
  }

  @Test
  void errorMessageIsNeverStoredOrLogged(CapturedOutput output) {
    UUID id = jobs.enqueue(JobType.EXTRACT, documentId);
    handler.willDo(doc -> {
      throw new StackOverflowError(SECRET);
    });

    worker.pollOnce();

    String storedRow =
        jdbc.sql("select row_to_json(j)::text from jobs.job j where id = :id")
            .param("id", id)
            .query(String.class)
            .single();
    assertThat(storedRow).doesNotContain("ZZ-FAKE").contains("internal_error");
    assertThat(output.getAll())
        .doesNotContain("ZZ-FAKE")
        .contains(id.toString())
        .contains("java.lang.StackOverflowError");
  }

  @Test
  void handlerThatRunsPastItsTimeLimitFailsWithParseTimeoutAndTheNextJobRuns() {
    UUID slowDocument = UUID.randomUUID();
    UUID slow = jobs.enqueue(JobType.EXTRACT, slowDocument);
    clock.advance(Duration.ofSeconds(1));
    UUID next = jobs.enqueue(JobType.EXTRACT, documentId);
    CountDownLatch neverReleased = new CountDownLatch(1);
    handler.willDo(doc -> doc.equals(slowDocument) ? blockOn(neverReleased) : JobOutcome.success());
    JobsProperties shortLimit =
        new JobsProperties(
            Duration.ofSeconds(1),
            Duration.ofMinutes(10),
            Duration.ofMillis(200),
            2,
            Duration.ofSeconds(30),
            false);

    try (JobWorker limited =
        new JobWorker(
            repository, List.of(handler), new RetryPolicy(), clock, shortLimit, "worker-limit")) {
      limited.pollOnce();
      limited.pollOnce();
    } finally {
      neverReleased.countDown();
    }

    assertThat(jobs.status(slow).orElseThrow())
        .isEqualTo(
            new JobView(
                slow,
                JobType.EXTRACT,
                slowDocument,
                JobStatus.FAILED,
                1,
                JobErrorCode.PARSE_TIMEOUT));
    assertThat(jobs.status(next).orElseThrow().status()).isEqualTo(JobStatus.DONE);
  }

  @Test
  void requeueOfAQueuedJobInBackoffResetsAttempts() {
    UUID id = jobs.enqueue(JobType.EXTRACT, documentId);
    handler.willThrow(new IllegalStateException("boom"));
    worker.pollOnce();

    jobs.requeue(id);

    assertThat(jobs.status(id).orElseThrow())
        .isEqualTo(new JobView(id, JobType.EXTRACT, documentId, JobStatus.QUEUED, 0, null));
    assertThat(row(id).nextRunAt()).isEqualTo(START);
  }

  @Test
  void requeueOfAFailedJobQueuesItWithAttemptsReset() {
    UUID id = jobs.enqueue(JobType.EXTRACT, documentId);
    handler.willReturn(JobOutcome.failure(JobErrorCode.NEEDS_OCR));
    worker.pollOnce();

    jobs.requeue(id);

    assertThat(jobs.status(id).orElseThrow())
        .isEqualTo(new JobView(id, JobType.EXTRACT, documentId, JobStatus.QUEUED, 0, null));
  }

  @Test
  void requeuedJobRunsOnTheNextPoll() {
    UUID id = jobs.enqueue(JobType.EXTRACT, documentId);
    handler.willReturn(JobOutcome.failure(JobErrorCode.NEEDS_OCR));
    worker.pollOnce();
    jobs.requeue(id);
    handler.willReturn(JobOutcome.success());

    worker.pollOnce();

    assertThat(jobs.status(id).orElseThrow().status()).isEqualTo(JobStatus.DONE);
    assertThat(handler.calls(documentId)).isEqualTo(2);
  }

  @Test
  void requeueOfADoneJobQueuesItAgainForReextraction() {
    UUID id = jobs.enqueue(JobType.EXTRACT, documentId);
    worker.pollOnce();

    jobs.requeue(id);

    assertThat(jobs.status(id).orElseThrow().status()).isEqualTo(JobStatus.QUEUED);
    assertThat(jobs.status(id).orElseThrow().attempts()).isZero();
  }

  @Test
  void requeueOfARunningJobIsRefused() {
    UUID id = jobs.enqueue(JobType.EXTRACT, documentId);
    repository.claimNext("other-worker", START, Set.of(JobType.EXTRACT));

    assertThatThrownBy(() -> jobs.requeue(id)).isInstanceOf(JobRunningException.class);
    assertThat(jobs.status(id).orElseThrow().status()).isEqualTo(JobStatus.RUNNING);
    assertThat(row(id).lockedBy()).isEqualTo("other-worker");
  }

  @Test
  void requeueOfAnUnknownJobIsRefused() {
    assertThatThrownBy(() -> jobs.requeue(UUID.randomUUID()))
        .isInstanceOf(UnknownJobException.class);
  }

  @Test
  void statusOfAnUnknownJobIsEmpty() {
    assertThat(jobs.status(UUID.randomUUID())).isEmpty();
  }

  // Blocks until released, interrupted by the worker's time limit, or 30 seconds pass.
  private static JobOutcome blockOn(CountDownLatch latch) {
    try {
      latch.await(30, TimeUnit.SECONDS);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
    }
    return JobOutcome.success();
  }

  private UUID enqueueAfter(CountDownLatch start) throws InterruptedException {
    start.await();
    return jobs.enqueue(JobType.EXTRACT, documentId);
  }

  private int rowCount() {
    return jdbc.sql("select count(*) from jobs.job").query(Integer.class).single();
  }

  private JobRow row(UUID id) {
    return JobRow.read(jdbc, id);
  }
}
