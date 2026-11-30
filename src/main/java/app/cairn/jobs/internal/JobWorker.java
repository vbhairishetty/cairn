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
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.locks.Condition;
import java.util.concurrent.locks.ReentrantLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Claims due jobs and runs their handlers. Logs carry job ids, document ids, codes and exception
 * class names only, never exception messages (TM-08).
 */
public class JobWorker implements AutoCloseable {

  private static final Logger log = LoggerFactory.getLogger(JobWorker.class);

  private final JobRepository repository;
  private final Map<JobType, JobHandler> handlers;
  private final RetryPolicy retryPolicy;
  private final Clock clock;
  private final Duration lease;
  private final Duration handlerTimeout;
  private final int maxStuckHandlers;
  // A new thread when the last one is still busy, so a handler that ignores its interrupt cannot
  // block later jobs.
  private final ExecutorService handlerThreads =
      Executors.newCachedThreadPool(runnable -> {
        Thread thread = new Thread(runnable, "cairn-job-handler");
        thread.setDaemon(true);
        return thread;
      });
  private final String workerId;

  // Guards the fields below, so after pause() returns no new claim can start, and idle waits see
  // both polls in flight and handler calls whose thread has not returned yet.
  private final ReentrantLock lock = new ReentrantLock();
  private final Condition idle = lock.newCondition();
  private boolean paused;
  private boolean stuck;
  private int inFlight;
  // Counted from the moment a handler thread starts until it returns. One worker runs one call at
  // a time, so any call still live when a poll starts is one that ran past its limit.
  private int liveCalls;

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
    this.handlerTimeout = properties.handlerTimeout();
    this.maxStuckHandlers = properties.maxStuckHandlers();
    this.workerId = Objects.requireNonNull(workerId, "workerId");
  }

  /**
   * Takes back expired leases, then claims and runs at most one due job. Returns true when it ran a
   * job, false when paused, interrupted, held back by stuck handler calls, or nothing was due.
   */
  public boolean pollOnce() {
    // An interrupted thread is being stopped; claiming now would charge an attempt for nothing.
    if (Thread.currentThread().isInterrupted() || !enter()) {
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

  /** Stops the handler threads; a call still running is interrupted. */
  @Override
  public void close() {
    handlerThreads.shutdownNow();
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
      while (inFlight > 0 || liveCalls > 0) {
        if (remaining <= 0) {
          return false;
        }
        remaining = idle.awaitNanos(remaining);
      }
      return true;
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      return inFlight == 0 && liveCalls == 0;
    } finally {
      lock.unlock();
    }
  }

  private void run(ClaimedJob job) {
    Optional<JobOutcome> result = handle(job);
    if (result.isEmpty()) {
      release(job);
      return;
    }
    JobOutcome outcome = result.get();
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

  // Runs the handler on its own thread under the time limit. Nothing it throws escapes, not even
  // an Error, so the claim is always recorded through the fenced update and the worker keeps
  // running. Only class names are logged, since a message may hold document text. Returns empty
  // when this worker's thread was interrupted, which means it is being stopped.
  private Optional<JobOutcome> handle(ClaimedJob job) {
    JobHandler handler = handlers.get(job.type());
    Future<JobOutcome> call = handlerThreads.submit(() -> countedCall(handler, job));
    try {
      JobOutcome outcome = call.get(handlerTimeout.toNanos(), TimeUnit.NANOSECONDS);
      return Optional.of(
          outcome == null ? JobOutcome.failure(JobErrorCode.INTERNAL_ERROR) : outcome);
    } catch (ExecutionException e) {
      Throwable cause = e.getCause() == null ? e : e.getCause();
      logAttemptProblem(job, "threw", cause.getClass().getName());
      return Optional.of(JobOutcome.failure(JobErrorCode.INTERNAL_ERROR));
    } catch (TimeoutException e) {
      // Not retried: a document that hangs the parser once would hang it again and cost a thread.
      call.cancel(true);
      logAttemptProblem(job, "ran past its time limit", "none");
      return Optional.of(JobOutcome.failure(JobErrorCode.PARSE_TIMEOUT));
    } catch (InterruptedException e) {
      call.cancel(true);
      Thread.currentThread().interrupt();
      logAttemptProblem(job, "was interrupted", "none");
      return Optional.empty();
    }
  }

  // Counts inside the task, so a call cancelled before its thread starts is never counted.
  private JobOutcome countedCall(JobHandler handler, ClaimedJob job) {
    lock.lock();
    try {
      liveCalls++;
    } finally {
      lock.unlock();
    }
    try {
      return handler.handle(job.documentId());
    } finally {
      lock.lock();
      try {
        liveCalls--;
        signalIfIdle();
      } finally {
        lock.unlock();
      }
    }
  }

  // The interrupt is cleared while the row is written so the database call is not disturbed.
  private void release(ClaimedJob job) {
    boolean interrupted = Thread.interrupted();
    try {
      if (repository.release(job, now())) {
        log.info("job released on stop jobId={} documentId={}", job.id(), job.documentId());
      } else {
        log.warn("job lease lost before the result was saved jobId={}", job.id());
      }
    } finally {
      if (interrupted) {
        Thread.currentThread().interrupt();
      }
    }
  }

  private static void logAttemptProblem(ClaimedJob job, String what, String exception) {
    log.warn(
        "job attempt {} jobId={} documentId={} attempt={} exception={}",
        what,
        job.id(),
        job.documentId(),
        job.attempt(),
        exception);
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
      if (liveCalls >= maxStuckHandlers) {
        if (!stuck) {
          stuck = true;
          log.warn("job handler calls stuck count={}", liveCalls);
        }
        return false;
      }
      if (stuck) {
        stuck = false;
        log.info("job handler calls no longer stuck count={}", liveCalls);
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
      signalIfIdle();
    } finally {
      lock.unlock();
    }
  }

  // Caller holds the lock.
  private void signalIfIdle() {
    if (inFlight == 0 && liveCalls == 0) {
      idle.signalAll();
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
