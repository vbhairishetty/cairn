package app.cairn.jobs.internal;

import app.cairn.jobs.JobQueue;
import app.cairn.jobs.JobRunningException;
import app.cairn.jobs.JobType;
import app.cairn.jobs.JobView;
import app.cairn.jobs.UnknownJobException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

@Service
class DefaultJobQueue implements JobQueue {

  private static final Logger log = LoggerFactory.getLogger(DefaultJobQueue.class);

  private final JobRepository repository;
  private final JobWorker worker;
  private final Clock clock;

  DefaultJobQueue(JobRepository repository, JobWorker worker, Clock clock) {
    this.repository = repository;
    this.worker = worker;
    this.clock = clock;
  }

  @Override
  public UUID enqueue(JobType type, UUID documentId) {
    Objects.requireNonNull(type, "type");
    Objects.requireNonNull(documentId, "documentId");
    UUID id = UUID.randomUUID();
    if (repository.insertIfAbsent(id, type, documentId, now())) {
      log.info("job queued jobId={} documentId={} type={}", id, documentId, type.code());
      return id;
    }
    // The insert lost to an existing or concurrent row, which is committed by now.
    return repository
        .findId(type, documentId)
        .orElseThrow(() -> new IllegalStateException("job row missing after conflict"));
  }

  @Override
  public void requeue(UUID jobId) {
    Objects.requireNonNull(jobId, "jobId");
    if (repository.requeue(jobId, now())) {
      log.info("job requeued jobId={}", jobId);
      return;
    }
    if (repository.find(jobId).isEmpty()) {
      throw new UnknownJobException();
    }
    throw new JobRunningException();
  }

  @Override
  public Optional<JobView> status(UUID jobId) {
    Objects.requireNonNull(jobId, "jobId");
    return repository.find(jobId);
  }

  @Override
  public void pause() {
    worker.pause();
    log.info("job worker paused");
  }

  @Override
  public void resume() {
    worker.resume();
    log.info("job worker resumed");
  }

  @Override
  public boolean awaitIdle(Duration timeout) {
    Objects.requireNonNull(timeout, "timeout");
    return worker.awaitIdle(timeout);
  }

  private Instant now() {
    return clock.instant().truncatedTo(ChronoUnit.MICROS);
  }
}
