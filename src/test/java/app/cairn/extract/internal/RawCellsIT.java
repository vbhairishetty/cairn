package app.cairn.extract.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import app.cairn.documents.DocumentStore;
import app.cairn.documents.UploadTestData;
import app.cairn.extract.RawCells;
import app.cairn.jobs.JobOutcome;
import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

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
