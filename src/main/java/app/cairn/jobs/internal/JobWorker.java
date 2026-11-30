package app.cairn.jobs.internal;

import app.cairn.jobs.JobErrorCode;
import app.cairn.jobs.JobHandler;
import app.cairn.jobs.JobOutcome;
import app.cairn.jobs.JobType;
import app.cairn.jobs.internal.RetryPolicy.Decision;
import app.cairn.jobs.internal.RetryPolicy.Fail;
import app.cairn.jobs.internal.RetryPolicy.Retry;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.locks.Condition;
import java.util.concurrent.locks.ReentrantLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Claims due jobs and runs their handlers. Logs carry job ids, document ids, codes and exception
 * class names only, never exception messages (TM-08).
 */
public class JobWorker {

  private static final Logger log = LoggerFactory.getLogger(JobWorker.class);

  private final JobRepository repository;
  private final Map<JobType, JobHandler> handlers;
  private final RetryPolicy retryPolicy;
  private final Clock clock;
  private final Duration lease;
  private final String workerId;

  // Guards paused and inFlight together, so after pause() returns no new claim can start.
  private final ReentrantLock lock = new ReentrantLock();
  private final Condition idle = lock.newCondition();
  private boolean paused;
  private int inFlight;

  public JobWorker(
      JobRepository repository,
      List<JobHandler> handlers,
      RetryPolicy retryPolicy,
      Clock clock,
      JobsProperties properties,
      String workerId) {
    this.repository = Objects.requireNonNull(repository, "repository");
    this.handlers = byType(handlers);
    this.retryPolicy = Objects.requireNonNull(retryPolicy, "retryPolicy");
    this.clock = Objects.requireNonNull(clock, "clock");
    this.lease = properties.lease();
    this.workerId = Objects.requireNonNull(workerId, "workerId");
  }

  /**
   * Takes back expired leases, then claims and runs at most one due job. Returns true when it ran a
   * job, false when paused or nothing was due.
   */
  public boolean pollOnce() {
    if (!enter()) {
      return false;
    }
    try {
      Instant now = now();
      int recovered =
          repository.recoverExpiredLeases(now, now.minus(lease), RetryPolicy.MAX_ATTEMPTS);
      if (recovered > 0) {
        log.warn("expired job leases taken back count={}", recovered);
      }
      Optional<ClaimedJob> claimed = repository.claimNext(workerId, now, handlers.keySet());
      claimed.ifPresent(this::run);
      return claimed.isPresent();
    } finally {
      exit();
    }
  }

  void pause() {
    lock.lock();
    try {
      paused = true;
    } finally {
      lock.unlock();
    }
  }

  void resume() {
    lock.lock();
    try {
      paused = false;
    } finally {
      lock.unlock();
    }
  }

  boolean awaitIdle(Duration timeout) {
    long remaining = timeout.toNanos();
    lock.lock();
    try {
      while (inFlight > 0) {
        if (remaining <= 0) {
          return false;
        }
        remaining = idle.awaitNanos(remaining);
      }
      return true;
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      return inFlight == 0;
    } finally {
      lock.unlock();
    }
  }

  private void run(ClaimedJob job) {
    JobOutcome outcome = handle(job);
    Instant now = now();
    boolean recorded =
        switch (outcome) {
          case JobOutcome.Succeeded s -> recordSuccess(job, now);
          case JobOutcome.Failed f -> recordFailure(job, f.code(), now);
        };
    if (!recorded) {
      log.warn("job lease lost before the result was saved jobId={}", job.id());
    }
  }

  private JobOutcome handle(ClaimedJob job) {
    try {
      JobOutcome outcome = handlers.get(job.type()).handle(job.documentId());
      return outcome == null ? JobOutcome.failure(JobErrorCode.INTERNAL_ERROR) : outcome;
    } catch (RuntimeException e) {
      // The message may hold document text, so only the class name is logged.
      log.warn(
          "job attempt threw jobId={} documentId={} attempt={} exception={}",
          job.id(),
          job.documentId(),
          job.attempt(),
          e.getClass().getName());
      return JobOutcome.failure(JobErrorCode.INTERNAL_ERROR);
    }
  }

  private boolean recordSuccess(ClaimedJob job, Instant now) {
    boolean recorded = repository.markDone(job, now);
    if (recorded) {
      log.info(
          "job done jobId={} documentId={} attempt={}", job.id(), job.documentId(), job.attempt());
    }
    return recorded;
  }

  private boolean recordFailure(ClaimedJob job, JobErrorCode code, Instant now) {
    Decision decision = retryPolicy.afterFailure(job.attempt(), code);
    boolean recorded =
        switch (decision) {
          case Retry retry -> repository.markRetry(job, code, now.plus(retry.delay()), now);
          case Fail fail -> repository.markFailed(job, code, now);
        };
    if (recorded) {
      log.info(
          "job attempt failed jobId={} documentId={} attempt={} code={} retry={}",
          job.id(),
          job.documentId(),
          job.attempt(),
          code.code(),
          decision instanceof Retry);
    }
    return recorded;
  }

  private boolean enter() {
    lock.lock();
    try {
      if (paused) {
        return false;
      }
      inFlight++;
      return true;
    } finally {
      lock.unlock();
    }
  }

  private void exit() {
    lock.lock();
    try {
      inFlight--;
      if (inFlight == 0) {
        idle.signalAll();
      }
    } finally {
      lock.unlock();
    }
  }

  // Postgres keeps microseconds; truncating keeps the lease fence equal to the stored value.
  private Instant now() {
    return clock.instant().truncatedTo(ChronoUnit.MICROS);
  }

  private static Map<JobType, JobHandler> byType(List<JobHandler> handlers) {
    Map<JobType, JobHandler> byType = new EnumMap<>(JobType.class);
    for (JobHandler handler : handlers) {
      if (byType.putIfAbsent(handler.type(), handler) != null) {
        throw new IllegalStateException("two job handlers for type " + handler.type().code());
      }
    }
    return byType;
  }
}
