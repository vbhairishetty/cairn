package app.cairn.extract.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.awaitility.Awaitility.await;

import app.cairn.documents.DocumentStore;
import app.cairn.documents.UploadTestData;
import app.cairn.extract.RawCells;
import app.cairn.jobs.JobErrorCode;
import app.cairn.jobs.JobOutcome;
import com.zaxxer.hikari.HikariDataSource;
import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** Criteria 7 and 12: delete-everything removes every cell and leaves none behind a late writer. */
@ExtractIntegrationTest
class RawCellsIT {

  @Autowired private RawCells rawCells;
  @Autowired private ExtractionJobHandler handler;
  @Autowired private DocumentStore store;
  @Autowired private ScriptedCellExtractor extractor;
  @Autowired private CellsExtractedProbe probe;
  @Autowired private UploadTestData data;
  @Autowired private JdbcClient jdbc;
  @Autowired private RawCellRepository repository;
  @Autowired private PlatformTransactionManager transactions;
  @Autowired private DataSource dataSource;

  @BeforeEach
  void startEmpty() {
    jdbc.sql("delete from extract.raw_cell").update();
    data.reset();
    extractor.reset();
    probe.reset();
  }

  @Test
  void deleteAllRemovesEveryRow() {
    extractor.willReturn(new ExtractionResult.Cells(TestCells.cells("FAKE-A", 5)));
    handler.handle(TestDocuments.store(store));
    handler.handle(TestDocuments.store(store));

    rawCells.deleteAll();

    assertThat(RawCellRows.count(jdbc)).isZero();
  }

  @Test
  void deleteAllWaitsForAWriterPastItsRecheck() throws Exception {
    UUID documentId = TestDocuments.store(store);
    extractor.willReturn(new ExtractionResult.Cells(TestCells.cells("FAKE-A", 5)));
    CountDownLatch pastRecheck = new CountDownLatch(1);
    CountDownLatch release = new CountDownLatch(1);
    probe.willDo(event -> {
      pastRecheck.countDown();
      awaitQuietly(release);
    });
    ExecutorService pool = Executors.newFixedThreadPool(2);
    Future<JobOutcome> writer = pool.submit(() -> handler.handle(documentId));
    assertThat(pastRecheck.await(30, TimeUnit.SECONDS)).isTrue();
    // Delete everything removes and commits the document rows before it calls deleteAll().
    jdbc.sql("delete from documents.document where id = :id").param("id", documentId).update();

    Future<?> deleteAll = pool.submit(rawCells::deleteAll);
    await()
        .during(Duration.ofMillis(500))
        .atMost(Duration.ofSeconds(5))
        .until(() -> !deleteAll.isDone());
    release.countDown();
    JobOutcome written = writer.get(30, TimeUnit.SECONDS);
    deleteAll.get(30, TimeUnit.SECONDS);
    pool.shutdown();

    assertThat(written).isEqualTo(JobOutcome.success());
    assertThat(RawCellRows.count(jdbc)).isZero();
  }

  @Test
  void deleteAllInsideAnOuterTransactionIsRefused() {
    extractor.willReturn(new ExtractionResult.Cells(TestCells.cells("FAKE-A", 5)));
    handler.handle(TestDocuments.store(store));

    assertThatThrownBy(() ->
            new TransactionTemplate(transactions).executeWithoutResult(s -> rawCells.deleteAll()))
        .isInstanceOf(IllegalTransactionStateException.class);
    assertThat(RawCellRows.count(jdbc)).isEqualTo(5);
  }

  @Test
  void writerWaitingBehindDeleteAllRechecksAfterTheLockAndWritesNothing() throws Exception {
    UUID documentId = TestDocuments.store(store);
    extractor.willReturn(new ExtractionResult.Cells(TestCells.cells("FAKE-A", 5)));

    JobOutcome outcome = writeWhileDeleteEverythingRuns(documentId);

    assertThat(outcome).isEqualTo(JobOutcome.failure(JobErrorCode.INTERNAL_ERROR));
    assertThat(RawCellRows.count(jdbc, documentId)).isZero();
    assertThat(probe.seen()).isEmpty();
  }

  @Test
  void writerUnderRepeatableReadDefaultStillSeesTheDeletion() throws Exception {
    UUID documentId = TestDocuments.store(store);
    extractor.willReturn(new ExtractionResult.Cells(TestCells.cells("FAKE-A", 5)));
    JobOutcome outcome;
    try {
      sessionDefaultsToRepeatableRead(true);
      assertThat(jdbc.sql("show default_transaction_isolation").query(String.class).single())
          .as("new sessions default to repeatable read")
          .isEqualTo("repeatable read");

      outcome = writeWhileDeleteEverythingRuns(documentId);
    } finally {
      sessionDefaultsToRepeatableRead(false);
    }

    assertThat(outcome).isEqualTo(JobOutcome.failure(JobErrorCode.INTERNAL_ERROR));
    assertThat(RawCellRows.count(jdbc, documentId)).isZero();
    assertThat(probe.seen()).isEmpty();
  }

  @Test
  void deleteAllUnderRepeatableReadDefaultRemovesCellsAWriterCommitsWhileItWaits()
      throws Exception {
    UUID documentId = TestDocuments.store(store);
    extractor.willReturn(new ExtractionResult.Cells(TestCells.cells("FAKE-A", 5)));
    CountDownLatch pastRecheck = new CountDownLatch(1);
    CountDownLatch release = new CountDownLatch(1);
    probe.willDo(event -> {
      pastRecheck.countDown();
      awaitQuietly(release);
    });
    ExecutorService pool = Executors.newFixedThreadPool(2);
    JobOutcome written;
    try {
      sessionDefaultsToRepeatableRead(true);
      Future<JobOutcome> writer = pool.submit(() -> handler.handle(documentId));
      assertThat(pastRecheck.await(30, TimeUnit.SECONDS)).isTrue();
      jdbc.sql("delete from documents.document where id = :id").param("id", documentId).update();
      Future<?> deleteAll = pool.submit(rawCells::deleteAll);
      await().atMost(Duration.ofSeconds(30)).until(this::deleteAllWaitsForTheExclusiveLock);

      release.countDown();
      written = writer.get(30, TimeUnit.SECONDS);
      deleteAll.get(30, TimeUnit.SECONDS);
    } finally {
      release.countDown();
      pool.shutdown();
      sessionDefaultsToRepeatableRead(false);
    }

    assertThat(written).isEqualTo(JobOutcome.success());
    assertThat(RawCellRows.count(jdbc)).isZero();
  }

  @Test
  void deleteAllFailsFastWhenAWriterHoldsTheLock() throws Exception {
    extractor.willReturn(new ExtractionResult.Cells(TestCells.cells("FAKE-A", 5)));
    handler.handle(TestDocuments.store(store));
    // Test-only constructor: a 200 ms lock wait instead of the bean's 30 seconds.
    DefaultRawCells shortWait =
        new DefaultRawCells(repository, transactions, Duration.ofMillis(200));
    ExecutorService pool = Executors.newSingleThreadExecutor();
    Future<?> deleteAll;

    try (AdvisoryLockHolder writer = AdvisoryLockHolder.shared(jdbc, transactions)) {
      deleteAll = pool.submit(shortWait::deleteAll);
      Throwable thrown = catchThrowable(() -> deleteAll.get(10, TimeUnit.SECONDS));

      assertThat(thrown)
          .isInstanceOf(ExecutionException.class)
          .cause()
          .isInstanceOf(ExtractionException.class)
          .hasMessage("raw cells are busy")
          .hasNoCause();
    } finally {
      pool.shutdownNow();
    }
    assertThat(RawCellRows.count(jdbc)).isEqualTo(5);
  }

  // Delete everything holds the writers' lock exclusively while the handler queues behind it
  // (after its snapshot under repeatable read), removes the document row, then lets go.
  private JobOutcome writeWhileDeleteEverythingRuns(UUID documentId) throws Exception {
    ExecutorService pool = Executors.newSingleThreadExecutor();
    try {
      Future<JobOutcome> writer;
      try (AdvisoryLockHolder wipe = AdvisoryLockHolder.exclusive(jdbc, transactions)) {
        writer = pool.submit(() -> handler.handle(documentId));
        await().atMost(Duration.ofSeconds(30)).until(this::aWriterWaitsForTheSharedLock);
        jdbc.sql("delete from documents.document where id = :id").param("id", documentId).update();
      }
      return writer.get(30, TimeUnit.SECONDS);
    } finally {
      pool.shutdown();
    }
  }

  private boolean deleteAllWaitsForTheExclusiveLock() {
    return jdbc.sql(
                """
                select count(*) from pg_locks
                where locktype = 'advisory' and classid::bigint = :namespace and objid = 0
                  and objsubid = 2 and mode = 'ExclusiveLock' and not granted
                """)
            .param("namespace", RawCellRepository.WRITERS_LOCK_NAMESPACE)
            .query(Integer.class)
            .single()
        > 0;
  }

  private boolean aWriterWaitsForTheSharedLock() {
    return jdbc.sql(
                """
                select count(*) from pg_locks
                where locktype = 'advisory' and classid::bigint = :namespace and objid = 0
                  and objsubid = 2 and mode = 'ShareLock' and not granted
                """)
            .param("namespace", RawCellRepository.WRITERS_LOCK_NAMESPACE)
            .query(Integer.class)
            .single()
        > 0;
  }

  // Role settings apply to new sessions, so the pool's open connections are replaced.
  private void sessionDefaultsToRepeatableRead(boolean repeatableRead) {
    if (repeatableRead) {
      jdbc.sql("alter role current_user set default_transaction_isolation = 'repeatable read'")
          .update();
    } else {
      jdbc.sql("alter role current_user reset default_transaction_isolation").update();
    }
    ((HikariDataSource) dataSource).getHikariPoolMXBean().softEvictConnections();
  }

  private static void awaitQuietly(CountDownLatch latch) {
    try {
      if (!latch.await(30, TimeUnit.SECONDS)) {
        throw new IllegalStateException("not released");
      }
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      throw new IllegalStateException("interrupted");
    }
  }
}
