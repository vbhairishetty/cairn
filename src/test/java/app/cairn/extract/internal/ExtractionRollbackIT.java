package app.cairn.extract.internal;

import static org.assertj.core.api.Assertions.assertThat;

import app.cairn.documents.DocumentStore;
import app.cairn.documents.UploadTestData;
import app.cairn.jobs.JobErrorCode;
import app.cairn.jobs.JobOutcome;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

/** Criteria 6, 7 and 10: a failure inside or before the transaction keeps the previous rows. */
@ExtractIntegrationTest
class ExtractionRollbackIT {

  private static final JobOutcome INTERNAL_ERROR = JobOutcome.failure(JobErrorCode.INTERNAL_ERROR);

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
  void listenerThatThrowsRollsBackAndKeepsThePreviousRows() {
    UUID documentId = TestDocuments.store(store);
    List<ExtractedCell> first = TestCells.cells("FAKE-A", 3);
    extractor.willReturn(new ExtractionResult.Cells(first));
    handler.handle(documentId);
    extractor.willReturn(new ExtractionResult.Cells(TestCells.cells("FAKE-B", 2)));
    probe.throwWith("FAKE listener failure");

    JobOutcome outcome = handler.handle(documentId);

    assertThat(outcome).isEqualTo(INTERNAL_ERROR);
    assertThat(RawCellRows.cells(jdbc, documentId)).containsExactlyElementsOf(first);
  }

  @Test
  void interruptArrivingInsideTheTransactionRollsBackAndKeepsThePreviousRows() {
    UUID documentId = TestDocuments.store(store);
    List<ExtractedCell> first = TestCells.cells("FAKE-A", 3);
    extractor.willReturn(new ExtractionResult.Cells(first));
    handler.handle(documentId);
    extractor.willReturn(new ExtractionResult.Cells(TestCells.cells("FAKE-B", 2)));
    // The worker's time limit runs out while the listeners work.
    probe.willDo(event -> Thread.currentThread().interrupt());

    JobOutcome outcome;
    boolean flagAfter;
    try {
      outcome = handler.handle(documentId);
    } finally {
      flagAfter = Thread.interrupted();
    }

    assertThat(outcome).isEqualTo(INTERNAL_ERROR);
    assertThat(flagAfter).isTrue();
    assertThat(RawCellRows.cells(jdbc, documentId)).containsExactlyElementsOf(first);
  }

  @Test
  void documentDeletedBeforeTheTransactionWritesAndPublishesNothing() {
    UUID documentId = TestDocuments.store(store);
    extractor.willDo((id, pdf) -> {
      jdbc.sql("delete from documents.document where id = :id").param("id", id).update();
      return new ExtractionResult.Cells(TestCells.cells("FAKE-A", 3));
    });

    JobOutcome outcome = handler.handle(documentId);

    assertThat(outcome).isEqualTo(INTERNAL_ERROR);
    assertThat(RawCellRows.count(jdbc, documentId)).isZero();
    assertThat(probe.seen()).isEmpty();
  }

  @Test
  void unknownDocumentFailsBeforeTheExtractorRuns() {
    JobOutcome outcome = handler.handle(UUID.randomUUID());

    assertThat(outcome).isEqualTo(INTERNAL_ERROR);
    assertThat(extractor.calls()).isZero();
    assertThat(probe.seen()).isEmpty();
  }

  @Test
  void invalidCellsFailBeforeTheTransactionAndKeepThePreviousRows() {
    UUID documentId = TestDocuments.store(store);
    List<ExtractedCell> first = TestCells.cells("FAKE-A", 3);
    extractor.willReturn(new ExtractionResult.Cells(first));
    handler.handle(documentId);
    extractor.willReturn(
        new ExtractionResult.Cells(
            List.of(TestCells.cell(1, 0, 0, "FAKE-B"), TestCells.cell(1, 0, 0, "FAKE-C"))));

    JobOutcome outcome = handler.handle(documentId);

    assertThat(outcome).isEqualTo(INTERNAL_ERROR);
    assertThat(RawCellRows.cells(jdbc, documentId)).containsExactlyElementsOf(first);
    assertThat(probe.seen()).hasSize(1);
  }
}
