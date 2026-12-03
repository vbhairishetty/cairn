package app.cairn.extract.internal;

import static org.assertj.core.api.Assertions.assertThat;

import app.cairn.documents.DocumentStore;
import app.cairn.documents.UploadTestData;
import app.cairn.jobs.JobOutcome;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Criterion 5: a stuck call and its retry for one document can both commit, one after the other,
 * and the document ends with exactly one call's set.
 */
@ExtractIntegrationTest
class ExtractionJobConcurrencyIT {

  private static final int CELLS = 20_000;

  @Autowired private ExtractionJobHandler handler;
  @Autowired private DocumentStore store;
  @Autowired private ScriptedCellExtractor extractor;
  @Autowired private CellsExtractedProbe probe;
  @Autowired private UploadTestData data;
  @Autowired private JdbcClient jdbc;

  @BeforeEach
  void startEmpty() {
    jdbc.sql("delete from extract.raw_cell").update();
    data.reset();
    extractor.reset();
    probe.reset();
  }

  @Test
  void twoCallsReleasedTogetherBothSucceedAndLeaveExactlyOneSet() throws Exception {
    UUID documentId = TestDocuments.store(store);
    List<List<ExtractedCell>> sets =
        List.of(TestCells.cells("FAKE-A", CELLS), TestCells.cells("FAKE-B", CELLS));
    AtomicInteger call = new AtomicInteger();
    CountDownLatch arrived = new CountDownLatch(2);
    CountDownLatch release = new CountDownLatch(1);
    extractor.willDo((id, pdf) -> {
      List<ExtractedCell> mine = sets.get(call.getAndIncrement());
      arrived.countDown();
      await(release);
      return new ExtractionResult.Cells(mine);
    });
    ExecutorService pool = Executors.newFixedThreadPool(2);

    Future<JobOutcome> stuck = pool.submit(() -> handler.handle(documentId));
    Future<JobOutcome> retry = pool.submit(() -> handler.handle(documentId));
    assertThat(arrived.await(30, TimeUnit.SECONDS)).isTrue();
    release.countDown();
    JobOutcome first = stuck.get(120, TimeUnit.SECONDS);
    JobOutcome second = retry.get(120, TimeUnit.SECONDS);
    pool.shutdown();

    assertThat(List.of(first, second)).containsOnly(JobOutcome.success());
    assertThat(RawCellRows.count(jdbc, documentId)).isEqualTo(CELLS);
    assertThat(textPrefixes(documentId)).hasSize(1).isSubsetOf(Set.of("FAKE-A", "FAKE-B"));
    assertThat(probe.seen()).hasSize(2);
  }

  @Test
  void writerHoldsTheSharedAndDocumentLocksUnderAThirtySecondLockTimeout() {
    UUID documentId = TestDocuments.store(store);
    AtomicReference<String> lockTimeout = new AtomicReference<>();
    AtomicReference<List<String>> locks = new AtomicReference<>();
    probe.willDo(event -> {
      lockTimeout.set(jdbc.sql("show lock_timeout").query(String.class).single());
      locks.set(
          jdbc.sql(
                  """
                  select classid || ':' || objid || ':' || mode from pg_locks
                  where locktype = 'advisory' and pid = pg_backend_pid() and objsubid = 2
                  order by mode
                  """)
              .query(String.class)
              .list());
    });
    long documentKey =
        Integer.toUnsignedLong(
            jdbc.sql("select hashtext(cast(:id as text))")
                .param("id", documentId)
                .query(Integer.class)
                .single());

    JobOutcome outcome = handler.handle(documentId);

    assertThat(outcome).isEqualTo(JobOutcome.success());
    assertThat(lockTimeout.get()).isEqualTo("30s");
    assertThat(RawCellRepository.DOCUMENT_LOCK_NAMESPACE)
        .as("a document key can never equal the writers' key")
        .isNotEqualTo(RawCellRepository.WRITERS_LOCK_NAMESPACE);
    assertThat(locks.get())
        .containsExactly(
            RawCellRepository.DOCUMENT_LOCK_NAMESPACE + ":" + documentKey + ":ExclusiveLock",
            RawCellRepository.WRITERS_LOCK_NAMESPACE + ":0:ShareLock");
  }

  private List<String> textPrefixes(UUID documentId) {
    return jdbc.sql(
            """
            select distinct split_part(raw_text, '-', 1) || '-' || split_part(raw_text, '-', 2)
            from extract.raw_cell where document_id = :id
            """)
        .param("id", documentId)
        .query(String.class)
        .list();
  }

  private static void await(CountDownLatch latch) {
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
