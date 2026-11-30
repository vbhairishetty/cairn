package app.cairn.documents.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import app.cairn.documents.DocumentKind;
import app.cairn.documents.StoredDocument;
import app.cairn.documents.SyntheticPdfs;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.util.unit.DataSize;

class DefaultDocumentStoreTest {

  @TempDir Path dir;

  private PdfInspector inspector;

  @AfterEach
  void closeInspector() {
    inspector.close();
  }

  @Test
  void databaseFailureAfterTheMoveDeletesTheStoredFileAndRethrows() throws IOException {
    DataAccessResourceFailureException failure =
        new DataAccessResourceFailureException("synthetic database outage");
    DefaultDocumentStore store = storeWith(new FailingInsertRepository(failure));

    assertThatThrownBy(() ->
            store.store(DocumentKind.SBC, new ByteArrayInputStream(SyntheticPdfs.withPages(1))))
        .isSameAs(failure);
    try (Stream<Path> listing = Files.list(dir)) {
      assertThat(listing).isEmpty();
    }
  }

  private DefaultDocumentStore storeWith(DocumentRepository repository) {
    inspector = new PdfInspector(50, Duration.ofSeconds(30), dir);
    return new DefaultDocumentStore(
        repository,
        new LocalFileStore(dir),
        inspector,
        Clock.fixed(Instant.parse("2026-11-30T10:00:00Z"), ZoneOffset.UTC),
        new DocumentsProperties(dir, DataSize.ofMegabytes(10), 50, Duration.ofSeconds(30)));
  }

  /** Finds nothing and fails every insert, as a database that went away would. */
  private static final class FailingInsertRepository extends DocumentRepository {
    private final RuntimeException failure;

    FailingInsertRepository(RuntimeException failure) {
      super(null);
      this.failure = failure;
    }

    @Override
    java.util.Optional<StoredDocument> findBySha256(String sha256) {
      return java.util.Optional.empty();
    }

    @Override
    void insert(StoredDocument document, String storageName, Instant uploadedAt) {
      throw failure;
    }
  }
}
