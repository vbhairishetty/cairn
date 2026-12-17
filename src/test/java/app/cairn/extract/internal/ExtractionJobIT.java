package app.cairn.extract.internal;

import static org.assertj.core.api.Assertions.assertThat;

import app.cairn.documents.DocumentStore;
import app.cairn.documents.UploadTestData;
import app.cairn.extract.CellSection;
import app.cairn.jobs.JobErrorCode;
import app.cairn.jobs.JobHandler;
import app.cairn.jobs.JobQueue;
import app.cairn.jobs.JobStatus;
import app.cairn.jobs.JobType;
import app.cairn.jobs.JobView;
import app.cairn.jobs.internal.JobWorker;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.simple.JdbcClient;

/** Criteria 3, 4 and 14: the worker runs the real handler, which stores the cells as one set. */
@ExtractIntegrationTest
class ExtractionJobIT {

  @Autowired private ApplicationContext context;
  @Autowired private JobQueue jobs;
  @Autowired private JobWorker worker;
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
  void theRealHandlerIsTheOnlyExtractHandler() {
    assertThat(context.getBeansOfType(JobHandler.class).values())
        .singleElement()
        .isInstanceOf(ExtractionJobHandler.class)
        .extracting(JobHandler::type)
        .isEqualTo(JobType.EXTRACT);
  }

  @Test
  void jobWithThreeValidCellsEndsDoneWithExactlyThoseRows() {
    UUID documentId = TestDocuments.store(store);
    List<ExtractedCell> cells = TestCells.cells("FAKE-A", 3);
    extractor.willReturn(new ExtractionResult.Cells(cells));
    UUID jobId = jobs.enqueue(JobType.EXTRACT, documentId);

    worker.pollOnce();

    assertThat(jobs.status(jobId).orElseThrow().status()).isEqualTo(JobStatus.DONE);
    assertThat(RawCellRows.cells(jdbc, documentId)).containsExactlyElementsOf(cells);
    assertThat(RawCellRows.ids(jdbc, documentId)).hasSize(3).doesNotContainNull();
  }

  @Test
  void oneEventIsPublishedInsideTheTransactionAfterTheInsert() {
    UUID documentId = TestDocuments.store(store);
    extractor.willReturn(new ExtractionResult.Cells(TestCells.cells("FAKE-A", 3)));
    jobs.enqueue(JobType.EXTRACT, documentId);

    worker.pollOnce();

    assertThat(probe.seen()).containsExactly(new CellsExtractedProbe.Seen(documentId, 3, true));
  }

  @Test
  void theExtractorReadsTheStoredBytesOutsideAnyTransaction() {
    byte[] pdf = TestDocuments.uniquePdf();
    UUID documentId = TestDocuments.store(store, pdf);
    jobs.enqueue(JobType.EXTRACT, documentId);

    worker.pollOnce();

    assertThat(extractor.lastBytes()).isEqualTo(pdf);
    assertThat(extractor.transactionSeen()).isFalse();
  }

  @Test
  void runAgainWithTwoCellsReplacesTheSetWithFreshIds() {
    UUID documentId = TestDocuments.store(store);
    extractor.willReturn(new ExtractionResult.Cells(TestCells.cells("FAKE-A", 3)));
    UUID jobId = jobs.enqueue(JobType.EXTRACT, documentId);
    worker.pollOnce();
    List<UUID> firstIds = RawCellRows.ids(jdbc, documentId);
    List<ExtractedCell> second =
        List.of(TestCells.cell(2, 0, 0, "FAKE-B-0"), TestCells.cell(2, 0, 1, "FAKE-B-1"));
    extractor.willReturn(new ExtractionResult.Cells(second));
    jobs.requeue(jobId);

    worker.pollOnce();

    assertThat(jobs.status(jobId).orElseThrow().status()).isEqualTo(JobStatus.DONE);
    assertThat(RawCellRows.cells(jdbc, documentId)).containsExactlyElementsOf(second);
    assertThat(RawCellRows.ids(jdbc, documentId)).doesNotContainAnyElementsOf(firstIds);
    assertThat(probe.seen()).hasSize(2);
  }

  @Test
  void bboxIsStoredAsAnArrayOfFourNumbersAndAMissingOneAsNull() {
    UUID documentId = TestDocuments.store(store);
    List<ExtractedCell> cells =
        List.of(
            new ExtractedCell(
                1, CellSection.HEADER, 0, 0, "FAKE-HEADER", new Bbox(-1.5, 0.0, 612.0, 1.0E-3)),
            new ExtractedCell(1, CellSection.OTHER, 0, 0, "FAKE-OTHER", null));
    extractor.willReturn(new ExtractionResult.Cells(cells));
    jobs.enqueue(JobType.EXTRACT, documentId);

    worker.pollOnce();

    assertThat(RawCellRows.bboxTexts(jdbc, documentId))
        .containsExactly("[-1.5, 0.0, 612.0, 0.001]", null);
  }

  @Test
  void refusalFailsTheJobWithItsCodeAndKeepsThePreviousRows() {
    UUID documentId = TestDocuments.store(store);
    List<ExtractedCell> first = TestCells.cells("FAKE-A", 3);
    extractor.willReturn(new ExtractionResult.Cells(first));
    UUID jobId = jobs.enqueue(JobType.EXTRACT, documentId);
    worker.pollOnce();
    extractor.willReturn(new ExtractionResult.Refused(JobErrorCode.NEEDS_OCR));
    jobs.requeue(jobId);

    worker.pollOnce();

    assertThat(jobs.status(jobId).orElseThrow())
        .isEqualTo(
            new JobView(
                jobId, JobType.EXTRACT, documentId, JobStatus.FAILED, 1, JobErrorCode.NEEDS_OCR));
    assertThat(RawCellRows.cells(jdbc, documentId)).containsExactlyElementsOf(first);
  }
}
