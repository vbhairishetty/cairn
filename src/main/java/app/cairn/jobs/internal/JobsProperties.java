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
 * @param handlerTimeout longest a single handler call may run before it is interrupted and the
 *     attempt counts as {@code internal_error}; shorter than the lease
 * @param workerEnabled whether the background poller runs; tests turn it off to poll by hand
 */
@ConfigurationProperties("cairn.jobs")
public record JobsProperties(
    @DefaultValue("1s") Duration pollInterval,
    @DefaultValue("10m") Duration lease,
    @DefaultValue("5m") Duration handlerTimeout,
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
    if (pollInterval.compareTo(lease) >= 0) {
      throw new IllegalArgumentException(
          "cairn.jobs.poll-interval must be shorter than cairn.jobs.lease");
    }
  }
}
