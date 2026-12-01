package app.cairn.documents.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import app.cairn.documents.DocumentKind;
import app.cairn.documents.DocumentStorageException;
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
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.util.unit.DataSize;

class DefaultDocumentStoreTest {

  private static final String OUTAGE = "synthetic database outage";

  @TempDir Path dir;

  private PdfInspector inspector;

  @AfterEach
  void closeInspector() {
    inspector.close();
  }

  @Test
  void databaseFailureAfterTheMoveDeletesTheStoredFile() throws IOException {
    DefaultDocumentStore store = storeWith(new FailingRepository(false));

    Throwable thrown = catchThrowable(() -> store.store(DocumentKind.SBC, pdf()));

    assertThat(thrown).isNotNull();
    try (Stream<Path> listing = Files.list(dir)) {
      assertThat(listing).containsExactly(dir.resolve("multipart"));
    }
  }

  @Test
  void databaseFailureOnInsertIsAStorageErrorWithoutCauseOrMessage() {
    DefaultDocumentStore store = storeWith(new FailingRepository(false));

    Throwable thrown = catchThrowable(() -> store.store(DocumentKind.SBC, pdf()));

    assertThat(thrown).isInstanceOf(DocumentStorageException.class).hasNoCause();
    assertThat(thrown.getMessage()).doesNotContain(OUTAGE);
  }

  @Test
  void databaseFailureOnLookupIsAStorageErrorWithoutCauseOrMessage() {
    DefaultDocumentStore store = storeWith(new FailingRepository(true));

    Throwable thrown = catchThrowable(() -> store.store(DocumentKind.SBC, pdf()));

    assertThat(thrown).isInstanceOf(DocumentStorageException.class).hasNoCause();
    assertThat(thrown.getMessage()).doesNotContain(OUTAGE);
  }

  @Test
  void databaseFailureOnFindIsAStorageErrorWithoutCauseOrMessage() {
    DefaultDocumentStore store = storeWith(new FailingRepository(true));

    Throwable thrown = catchThrowable(() -> store.find(UUID.randomUUID()));

    assertThat(thrown).isInstanceOf(DocumentStorageException.class).hasNoCause();
    assertThat(thrown.getMessage()).doesNotContain(OUTAGE);
  }

  private static ByteArrayInputStream pdf() {
    return new ByteArrayInputStream(SyntheticPdfs.withPages(1));
  }

  private DefaultDocumentStore storeWith(DocumentRepository repository) {
    DocumentsProperties properties =
        new DocumentsProperties(
            dir,
            DataSize.ofMegabytes(10),
            50,
            Duration.ofSeconds(30),
            2,
            Duration.ZERO,
            4,
            DataSize.ofMegabytes(64),
            DataSize.ofMegabytes(256));
    inspector = new PdfInspector(properties);
    return new DefaultDocumentStore(
        repository,
        new LocalFileStore(dir),
        inspector,
        Clock.fixed(Instant.parse("2026-11-30T10:00:00Z"), ZoneOffset.UTC),
        properties);
  }

  /** A database that went away: every insert fails, and lookups too when asked. */
  private static final class FailingRepository extends DocumentRepository {
    private final boolean lookupsFail;

    FailingRepository(boolean lookupsFail) {
      super(null);
      this.lookupsFail = lookupsFail;
    }

    @Override
    Optional<DocumentRow> findBySha256(String sha256) {
      if (lookupsFail) {
        throw new DataAccessResourceFailureException(OUTAGE);
      }
      return Optional.empty();
    }

    @Override
    Optional<StoredDocument> findById(UUID id) {
      throw new DataAccessResourceFailureException(OUTAGE);
    }

    @Override
    void insert(StoredDocument document, String storageName, Instant uploadedAt) {
      throw new DataAccessResourceFailureException(OUTAGE);
    }
  }
}
