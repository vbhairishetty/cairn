package app.cairn.jobs.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import app.cairn.jobs.JobType;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/** Covers the race where the conflicting row is deleted between the insert and the select. */
class DefaultJobQueueTest {

  private static final Clock CLOCK =
      Clock.fixed(Instant.parse("2026-11-30T10:00:00Z"), ZoneOffset.UTC);
  private static final JobsProperties PROPERTIES =
      new JobsProperties(
          Duration.ofSeconds(1),
          Duration.ofMinutes(10),
          Duration.ofMinutes(5),
          2,
          Duration.ofSeconds(30),
          true);

  private final JobWorker worker =
      new JobWorker(new JobRepository(null), List.of(), new RetryPolicy(), CLOCK, PROPERTIES, "w");

  @AfterEach
  void closeWorker() {
    worker.close();
  }

  @Test
  void enqueueRetriesTheInsertWhenTheConflictingRowVanished() {
    VanishingRowRepository repository = new VanishingRowRepository(false, true);
    DefaultJobQueue queue = new DefaultJobQueue(repository, worker, CLOCK);

    UUID id = queue.enqueue(JobType.EXTRACT, UUID.randomUUID());

    assertThat(repository.inserts.get()).isEqualTo(2);
    assertThat(id).isEqualTo(repository.lastInsertedId);
  }

  @Test
  void enqueueFailsWithAJobExceptionWhenTheRetryAlsoFindsNothing() {
    VanishingRowRepository repository = new VanishingRowRepository(false, false);
    DefaultJobQueue queue = new DefaultJobQueue(repository, worker, CLOCK);

    assertThatThrownBy(() -> queue.enqueue(JobType.EXTRACT, UUID.randomUUID()))
        .isInstanceOf(EnqueueConflictException.class);
    assertThat(repository.inserts.get()).isEqualTo(2);
  }

  /** Each insert reports the next scripted result; the select never finds a row. */
  private static final class VanishingRowRepository extends JobRepository {

    private final Deque<Boolean> insertResults;
    private final AtomicInteger inserts = new AtomicInteger();
    private UUID lastInsertedId;

    VanishingRowRepository(Boolean... insertResults) {
      super(null);
      this.insertResults = new ArrayDeque<>(List.of(insertResults));
    }

    @Override
    public boolean insertIfAbsent(UUID id, JobType type, UUID documentId, Instant now) {
      inserts.incrementAndGet();
      lastInsertedId = id;
      return insertResults.removeFirst();
    }

    @Override
    public Optional<UUID> findId(JobType type, UUID documentId) {
      return Optional.empty();
    }
  }
}
