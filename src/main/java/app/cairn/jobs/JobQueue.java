package app.cairn.jobs;

import java.time.Duration;
import java.util.Optional;
import java.util.UUID;

/** Durable queue of background jobs and control of the worker that runs them. */
public interface JobQueue {

  /** Queues a job for the type and document, or returns the id of the one that already exists. */
  UUID enqueue(JobType type, UUID documentId);

  /**
   * Puts a job that is not running back in the queue with its attempts reset to 0.
   *
   * @throws UnknownJobException when no job has the id
   * @throws JobRunningException when the job is running
   */
  void requeue(UUID jobId);

  /** Returns the job's current state, or empty for an unknown id. */
  Optional<JobView> status(UUID jobId);

  /** Stops the worker from claiming new jobs. A job already running finishes. */
  void pause();

  /** Lets the worker claim jobs again. */
  void resume();

  /**
   * Waits until no job is running in this worker and no timed-out handler call is still running;
   * returns false if the timeout passes first.
   */
  boolean awaitIdle(Duration timeout);
}
