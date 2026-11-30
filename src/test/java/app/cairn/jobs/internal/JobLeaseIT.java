package app.cairn.jobs.internal;

import static app.cairn.jobs.internal.JobsTestConfiguration.START;
import static org.assertj.core.api.Assertions.assertThat;

import app.cairn.jobs.JobErrorCode;
import app.cairn.jobs.JobOutcome;
import app.cairn.jobs.JobQueue;
import app.cairn.jobs.JobStatus;
import app.cairn.jobs.JobType;
import app.cairn.jobs.JobView;
import java.time.Duration;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

@JobsIntegrationTest
class JobLeaseIT {

  private static final Duration LEASE = Duration.ofMinutes(10);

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
  void runningJobWithAnExpiredLeaseIsQueuedAgainAndRunsWithTheAttemptCounted() {
    UUID id = jobs.enqueue(JobType.EXTRACT, documentId);
    crashedWorkerClaims();
    clock.advance(LEASE.plusSeconds(1));

    boolean worked = worker.pollOnce();

    assertThat(worked).isTrue();
    assertThat(handler.calls(documentId)).isEqualTo(1);
    assertThat(jobs.status(id).orElseThrow())
        .isEqualTo(new JobView(id, JobType.EXTRACT, documentId, JobStatus.DONE, 2, null));
  }

  @Test
  void leaseOfExactlyTheLeaseLengthHasNotExpired() {
    UUID id = jobs.enqueue(JobType.EXTRACT, documentId);
    crashedWorkerClaims();
    clock.advance(LEASE);

    boolean worked = worker.pollOnce();

    assertThat(worked).isFalse();
    assertThat(handler.calls(documentId)).isZero();
    assertThat(JobRow.read(jdbc, id).status()).isEqualTo("running");
    assertThat(JobRow.read(jdbc, id).lockedBy()).isEqualTo("crashed-worker");
  }

  @Test
  void expiredLeaseOnTheLastAttemptFailsTheJob() {
    UUID id = jobs.enqueue(JobType.EXTRACT, documentId);
    jdbc.sql("update jobs.job set attempts = 2 where id = :id").param("id", id).update();
    crashedWorkerClaims();
    clock.advance(LEASE.plusSeconds(1));

    boolean worked = worker.pollOnce();

    assertThat(worked).isFalse();
    assertThat(handler.calls(documentId)).isZero();
    assertThat(jobs.status(id).orElseThrow())
        .isEqualTo(
            new JobView(
                id, JobType.EXTRACT, documentId, JobStatus.FAILED, 3, JobErrorCode.INTERNAL_ERROR));
    assertThat(JobRow.read(jdbc, id).lockedAt()).isNull();
  }

  @Test
  void workerThatLostItsLeaseDoesNotOverwriteTheNewHolder() {
    UUID id = jobs.enqueue(JobType.EXTRACT, documentId);
    handler.willDo(doc -> {
      takeOverLease(id);
      return JobOutcome.success();
    });

    worker.pollOnce();

    assertThat(JobRow.read(jdbc, id).status()).isEqualTo("running");
    assertThat(JobRow.read(jdbc, id).lockedBy()).isEqualTo("new-holder");
  }

  private void crashedWorkerClaims() {
    assertThat(repository.claimNext("crashed-worker", clock.instant(), Set.of(JobType.EXTRACT)))
        .isPresent();
  }

  // Simulates another worker that recovered the lease and claimed the job while this one ran.
  private void takeOverLease(UUID id) {
    jdbc.sql(
            """
            update jobs.job set locked_by = 'new-holder', locked_at = locked_at + interval '1 second'
            where id = :id
            """)
        .param("id", id)
        .update();
  }
}
