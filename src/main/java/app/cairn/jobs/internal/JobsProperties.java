package app.cairn.jobs.internal;

import java.time.Duration;
import java.util.Objects;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Worker settings under {@code cairn.jobs}. Invalid values stop startup.
 *
 * @param pollInterval wait between polls when the queue is empty
 * @param lease how long a running job may hold its lock before another poll takes it back
 * @param handlerTimeout longest a single handler call may run before it is interrupted and the job
 *     fails with {@code parse_timeout}; shorter than the lease
 * @param maxStuckHandlers how many timed-out handler calls may still be running before the worker
 *     stops claiming; at least 1
 * @param stopWait how long stopping the worker waits for a running job before interrupting it
 * @param workerEnabled whether the background poller runs; tests turn it off to poll by hand
 */
@ConfigurationProperties("cairn.jobs")
public record JobsProperties(
    @DefaultValue("1s") Duration pollInterval,
    @DefaultValue("10m") Duration lease,
    @DefaultValue("5m") Duration handlerTimeout,
    @DefaultValue("2") int maxStuckHandlers,
    @DefaultValue("30s") Duration stopWait,
    @DefaultValue("true") boolean workerEnabled) {

  public JobsProperties {
    Objects.requireNonNull(pollInterval, "cairn.jobs.poll-interval");
    Objects.requireNonNull(lease, "cairn.jobs.lease");
    Objects.requireNonNull(handlerTimeout, "cairn.jobs.handler-timeout");
    if (!pollInterval.isPositive()) {
      throw new IllegalArgumentException("cairn.jobs.poll-interval must be positive");
    }
    if (!lease.isPositive()) {
      throw new IllegalArgumentException("cairn.jobs.lease must be positive");
    }
    if (!handlerTimeout.isPositive()) {
      throw new IllegalArgumentException("cairn.jobs.handler-timeout must be positive");
    }
    if (handlerTimeout.compareTo(lease) >= 0) {
      throw new IllegalArgumentException(
          "cairn.jobs.handler-timeout must be shorter than cairn.jobs.lease");
    }
    if (maxStuckHandlers < 1) {
      throw new IllegalArgumentException("cairn.jobs.max-stuck-handlers must be at least 1");
    }
    Objects.requireNonNull(stopWait, "cairn.jobs.stop-wait");
    if (!stopWait.isPositive()) {
      throw new IllegalArgumentException("cairn.jobs.stop-wait must be positive");
    }
    if (pollInterval.compareTo(lease) >= 0) {
      throw new IllegalArgumentException(
          "cairn.jobs.poll-interval must be shorter than cairn.jobs.lease");
    }
  }
}
