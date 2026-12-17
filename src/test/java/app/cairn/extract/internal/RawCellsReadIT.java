package app.cairn.extract.internal;

import static org.assertj.core.api.Assertions.assertThat;

import app.cairn.documents.DocumentStore;
import app.cairn.extract.CellSection;
import app.cairn.extract.RawCell;
import app.cairn.extract.RawCells;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Random;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.jdbc.core.simple.JdbcClient;

/** T-034a criteria 1 and 2: reading a document's cells through the extract API. */
@ExtractIntegrationTest
@ExtendWith(OutputCaptureExtension.class)
class RawCellsReadIT {

  @Autowired private RawCells rawCells;
  @Autowired private RawCellWriter writer;
  @Autowired private DocumentStore store;
  @Autowired private CellsExtractedProbe probe;
  @Autowired private JdbcClient jdbc;

  @BeforeEach
  void startEmpty() {
    jdbc.sql("delete from extract.raw_cell").update();
    probe.reset();
  }

  @Test
  void cellsComeBackByPageThenSectionOrdinalThenRowThenColumn() {
    UUID document = TestDocuments.store(store);
    List<ExtractedCell> inserted = new ArrayList<>(allPositions());
    Collections.shuffle(inserted, new Random(7));
    writer.replace(document, inserted);
    List<String> expected =
        allPositions().stream()
            .sorted(
                Comparator.comparingInt(ExtractedCell::page)
                    .thenComparingInt(c -> c.section().ordinal())
                    .thenComparingInt(ExtractedCell::row)
                    .thenComparingInt(ExtractedCell::col))
            .map(c -> position(c.page(), c.section(), c.row(), c.col()))
            .toList();

    List<RawCell> read = rawCells.forDocument(document);

    assertThat(read)
        .extracting(c -> position(c.page(), c.section(), c.row(), c.col()))
        .containsExactlyElementsOf(expected);
  }

  @Test
  void cellsCarryTheirStoredIdsAndText() {
    UUID document = TestDocuments.store(store);
    writer.replace(document, TestCells.cells("FAKE-A", 3));

    List<RawCell> read = rawCells.forDocument(document);

    assertThat(read)
        .extracting(RawCell::id)
        .containsExactlyElementsOf(RawCellRows.ids(jdbc, document));
    assertThat(read).extracting(RawCell::text).containsExactly("FAKE-A-0", "FAKE-A-1", "FAKE-A-2");
  }

  @Test
  void onlyTheRequestedDocumentsCellsComeBack() {
    UUID first = TestDocuments.store(store);
    UUID second = TestDocuments.store(store);
    writer.replace(first, TestCells.cells("FAKE-A", 2));
    writer.replace(second, TestCells.cells("FAKE-B", 4));

    assertThat(rawCells.forDocument(first)).hasSize(2);
    assertThat(rawCells.forDocument(second)).hasSize(4);
  }

  @Test
  void insideTheWritersTransactionItSeesCellsNotYetCommitted() {
    UUID document = TestDocuments.store(store);
    AtomicReference<List<RawCell>> seen = new AtomicReference<>();
    probe.willDo(event -> seen.set(rawCells.forDocument(event.documentId())));

    writer.replace(document, TestCells.cells("FAKE-A", 3));

    assertThat(seen.get())
        .extracting(RawCell::text)
        .containsExactly("FAKE-A-0", "FAKE-A-1", "FAKE-A-2");
  }

  @Test
  void anUnknownDocumentGivesAnEmptyList() {
    assertThat(rawCells.forDocument(UUID.randomUUID())).isEmpty();
  }

  @Test
  void aDocumentWithNoCellsGivesAnEmptyList() {
    UUID document = TestDocuments.store(store);

    assertThat(rawCells.forDocument(document)).isEmpty();
  }

  @Test
  void readingLogsNothingAndRecordsPrintNoCellText(CapturedOutput output) {
    UUID document = TestDocuments.store(store);
    writer.replace(document, TestCells.cells("FAKE-SECRET", 2));
    String before = output.getAll();

    List<RawCell> read = rawCells.forDocument(document);

    assertThat(output.getAll()).isEqualTo(before);
    assertThat(read.toString()).doesNotContain("FAKE-SECRET");
    assertThat(read.get(0).toString())
        .contains(read.get(0).id().toString(), "page=1", "section=SERVICES", "row=0", "col=0");
  }

  // Two pages, every section, and several rows and columns in each.
  private static List<ExtractedCell> allPositions() {
    List<ExtractedCell> cells = new ArrayList<>();
    for (int page = 1; page <= 2; page++) {
      for (CellSection section : CellSection.values()) {
        cells.add(cell(page, section, 0, 0));
        cells.add(cell(page, section, 0, 1));
        cells.add(cell(page, section, 1, 0));
      }
    }
    return cells;
  }

  private static String position(int page, CellSection section, int row, int col) {
    return page + ":" + section + ":" + row + ":" + col;
  }

  private static ExtractedCell cell(int page, CellSection section, int row, int col) {
    return new ExtractedCell(page, section, row, col, "FAKE-TEXT", null);
  }
}
