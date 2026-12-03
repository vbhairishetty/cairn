package app.cairn.documents.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import app.cairn.documents.DocumentKind;
import app.cairn.documents.DocumentStorageException;
import app.cairn.documents.StoredDocument;
import app.cairn.documents.SyntheticPdfs;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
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
  private static final String STORED = "33333333-3333-3333-3333-333333333333.pdf";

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

  @Test
  void fileStoreFailureOnOpenIsAStorageErrorWithoutCauseOrPath() {
    UUID id = UUID.randomUUID();
    DefaultDocumentStore store =
        storeWith(new RowRepository(id, STORED), new ThrowingFileStore(new LocalFileStore(dir)));

    Throwable thrown = catchThrowable(() -> store.open(id));

    assertThat(thrown).isInstanceOf(DocumentStorageException.class).hasNoCause();
    assertThat(thrown.getMessage())
        .doesNotContain(OUTAGE)
        .doesNotContain(STORED)
        .doesNotContain(dir.toString());
  }

  @Test
  void databaseFailureOnOpenIsAStorageErrorWithoutCauseOrMessage() {
    DefaultDocumentStore store = storeWith(new FailingRepository(true));

    Throwable thrown = catchThrowable(() -> store.open(UUID.randomUUID()));

    assertThat(thrown).isInstanceOf(DocumentStorageException.class).hasNoCause();
    assertThat(thrown.getMessage()).doesNotContain(OUTAGE);
  }

  @Test
  void openReadsTheFileUnderTheRowsStorageName() throws IOException {
    UUID id = UUID.randomUUID();
    DefaultDocumentStore store = storeWith(new RowRepository(id, STORED), new LocalFileStore(dir));
    Files.write(dir.resolve(STORED), new byte[] {7, 8, 9});

    byte[] read;
    try (InputStream in = store.open(id).orElseThrow()) {
      read = in.readAllBytes();
    }

    assertThat(read).containsExactly(7, 8, 9);
  }

  private static ByteArrayInputStream pdf() {
    return new ByteArrayInputStream(SyntheticPdfs.withPages(1));
  }

  private DefaultDocumentStore storeWith(DocumentRepository repository) {
    return storeWith(repository, new LocalFileStore(dir));
  }

  private DefaultDocumentStore storeWith(DocumentRepository repository, FileStore files) {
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
        files,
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
    Optional<DocumentRow> findRowById(UUID id) {
      throw new DataAccessResourceFailureException(OUTAGE);
    }

    @Override
    void insert(StoredDocument document, String storageName, Instant uploadedAt) {
      throw new DataAccessResourceFailureException(OUTAGE);
    }
  }

  /** Holds one document row with the given storage name. */
  private static final class RowRepository extends DocumentRepository {
    private final UUID id;
    private final String storageName;

    RowRepository(UUID id, String storageName) {
      super(null);
      this.id = id;
      this.storageName = storageName;
    }

    @Override
    Optional<DocumentRow> findRowById(UUID documentId) {
      if (!documentId.equals(id)) {
        return Optional.empty();
      }
      return Optional.of(
          new DocumentRow(
              new StoredDocument(id, DocumentKind.SBC, "0".repeat(64), 3, 1, false), storageName));
    }
  }

  /** A file store whose reads fail with a message that names a path. */
  private static final class ThrowingFileStore implements FileStore {
    private final FileStore delegate;

    ThrowingFileStore(FileStore delegate) {
      this.delegate = delegate;
    }

    @Override
    public InputStream open(String storageName) throws IOException {
      throw new IOException(OUTAGE + " /home/someone/data/" + storageName);
    }

    @Override
    public Path createTemp() throws IOException {
      return delegate.createTemp();
    }

    @Override
    public String commit(Path temp) throws IOException {
      return delegate.commit(temp);
    }

    @Override
    public boolean exists(String storageName) {
      return delegate.exists(storageName);
    }

    @Override
    public void restore(Path temp, String storageName) throws IOException {
      delegate.restore(temp, storageName);
    }

    @Override
    public void discardTemp(Path temp) {
      delegate.discardTemp(temp);
    }

    @Override
    public void discardStored(String storageName) {
      delegate.discardStored(storageName);
    }
  }
}
