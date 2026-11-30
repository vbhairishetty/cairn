package app.cairn.documents.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import app.cairn.CairnApplication;
import app.cairn.TestcontainersConfiguration;
import app.cairn.documents.DocumentKind;
import app.cairn.documents.DocumentsTestConfiguration;
import app.cairn.documents.StoreResult;
import app.cairn.documents.StoredDocument;
import app.cairn.documents.SyntheticPdfs;
import app.cairn.documents.UploadTestData;
import java.io.ByteArrayInputStream;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * The lost race, made deterministic: another upload inserts the same file between this upload's
 * lookup and its insert, so the real unique constraint on sha256 decides.
 */
// Eight uploads parse at once in the concurrency tests, above the default cap of 2 live parses.
@SpringBootTest(
    classes = CairnApplication.class,
    properties = {"cairn.jobs.worker-enabled=false", "cairn.documents.max-live-parses=8"})
@Import({TestcontainersConfiguration.class, DocumentsTestConfiguration.class})
class DocumentDuplicateKeyIT {

  private static final UUID WINNER = UUID.fromString("00000000-0000-0000-0000-00000000aaaa");
  private static final String WINNER_FILE = "00000000-0000-0000-0000-00000000aaaa.pdf";

  @Autowired private JdbcClient jdbc;
  @Autowired private LocalFileStore files;
  @Autowired private DocumentsProperties properties;
  @Autowired private Clock clock;
  @Autowired private UploadTestData data;

  private PdfInspector inspector;

  @BeforeEach
  void startEmpty() {
    data.reset();
    inspector =
        new PdfInspector(50, properties.parseTimeout(), 2, Duration.ZERO, properties.dataDir());
  }

  @AfterEach
  void closeInspector() {
    inspector.close();
  }

  @Test
  void uploadThatLosesTheInsertRaceReturnsTheWinnersDocument() throws Exception {
    byte[] pdf = SyntheticPdfs.withPages(2);
    DefaultDocumentStore store =
        new DefaultDocumentStore(
            new RowAppearsAfterFirstLookup(jdbc), files, inspector, clock, properties);
    java.nio.file.Files.write(data.dataDir().resolve(WINNER_FILE), pdf);
    AtomicReference<StoreResult> result = new AtomicReference<>();

    Throwable thrown =
        catchThrowable(
            () -> result.set(store.store(DocumentKind.SBC, new ByteArrayInputStream(pdf))));

    assertThat(thrown).isNull();
    assertThat(result.get()).isInstanceOf(StoreResult.Stored.class);
    StoredDocument document = ((StoreResult.Stored) result.get()).document();
    assertThat(document.id()).isEqualTo(WINNER);
    assertThat(document.created()).isFalse();
    assertThat(data.documentCount()).isEqualTo(1);
    assertThat(data.files()).extracting(Object::toString).containsExactly(WINNER_FILE);
  }

  /** The first lookup finds nothing, and the competing upload's row is inserted right then. */
  private static final class RowAppearsAfterFirstLookup extends DocumentRepository {
    private boolean first = true;

    RowAppearsAfterFirstLookup(JdbcClient jdbc) {
      super(jdbc);
    }

    @Override
    Optional<DocumentRow> findBySha256(String sha256) {
      if (first) {
        first = false;
        insert(
            new StoredDocument(WINNER, DocumentKind.SBC, sha256, 100, 2, true),
            WINNER_FILE,
            Instant.parse("2026-11-30T09:00:00Z"));
        return Optional.empty();
      }
      return super.findBySha256(sha256);
    }
  }
}
