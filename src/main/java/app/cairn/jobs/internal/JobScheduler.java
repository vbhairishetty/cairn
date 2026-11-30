package app.cairn.jobs.internal;

import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.SmartLifecycle;
import org.springframework.stereotype.Component;

/**
 * Runs the worker on one background thread: it drains due jobs, then waits one poll interval.
 * Turned off with {@code cairn.jobs.worker-enabled=false}.
 */
@Component
@ConditionalOnProperty(
    prefix = "cairn.jobs",
    name = "worker-enabled",
    havingValue = "true",
    matchIfMissing = true)
class JobScheduler implements SmartLifecycle {

  private static final Logger log = LoggerFactory.getLogger(JobScheduler.class);
  private static final long STOP_WAIT_SECONDS = 30;

  private final JobWorker worker;
  private final JobsProperties properties;
  private ScheduledExecutorService executor;
  private ScheduledFuture<?> schedule;

  JobScheduler(JobWorker worker, JobsProperties properties) {
    this.worker = worker;
    this.properties = properties;
  }

  @Override
  public synchronized void start() {
    executor =
        Executors.newSingleThreadScheduledExecutor(runnable -> {
          Thread thread = new Thread(runnable, "cairn-job-worker");
          thread.setDaemon(true);
          return thread;
        });
    long delayMs = properties.pollInterval().toMillis();
    schedule =
        executor.scheduleWithFixedDelay(this::drain, delayMs, delayMs, TimeUnit.MILLISECONDS);
  }

  @Override
  public synchronized void stop() {
    if (executor == null) {
      return;
    }
    schedule.cancel(false);
    executor.shutdown();
    try {
      if (!executor.awaitTermination(STOP_WAIT_SECONDS, TimeUnit.SECONDS)) {
        executor.shutdownNow();
      }
    } catch (InterruptedException e) {
      executor.shutdownNow();
      Thread.currentThread().interrupt();
    }
    executor = null;
  }

  @Override
  public synchronized boolean isRunning() {
    return executor != null;
  }

  // Nothing may escape, not even an Error: the executor would silently cancel every later run.
  // Only the class name is logged, since a message may hold document text.
  private void drain() {
    try {
      while (worker.pollOnce()) {
        // keep going until nothing is due
      }
    } catch (Throwable t) {
      log.error("job poll failed exception={}", t.getClass().getName());
    }
  }
}
