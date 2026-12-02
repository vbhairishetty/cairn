package app.cairn.documents.internal;

import app.cairn.documents.DocumentKind;
import app.cairn.documents.DocumentStorageException;
import app.cairn.documents.DocumentStore;
import app.cairn.documents.RejectionReason;
import app.cairn.documents.StoreResult;
import app.cairn.documents.StoredDocument;
import app.cairn.documents.UploadLimits;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.DigestOutputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.temporal.ChronoUnit;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;

/**
 * Streams an upload to a temporary file while hashing and counting it, checks it, then moves it to
 * a generated name and records it. Every failure path deletes what it wrote. Logs carry IDs and
 * codes only.
 */
@Service
class DefaultDocumentStore implements DocumentStore {

  private static final Logger log = LoggerFactory.getLogger(DefaultDocumentStore.class);
  private static final byte[] PDF_MAGIC = "%PDF-".getBytes(StandardCharsets.US_ASCII);
  private static final int BUFFER = 64 * 1024;

  private final DocumentRepository repository;
  private final FileStore files;
  private final PdfInspector inspector;
  private final Clock clock;
  private final UploadLimits limits;

  DefaultDocumentStore(
      DocumentRepository repository,
      FileStore files,
      PdfInspector inspector,
      Clock clock,
      DocumentsProperties properties) {
    this.repository = repository;
    this.files = files;
    this.inspector = inspector;
    this.clock = clock;
    this.limits =
        new UploadLimits(
            properties.maxBytes().toBytes(),
            properties.maxPages(),
            properties.parseSlotWait(),
            properties.maxDecodedBytes().toBytes());
  }

  @Override
  public StoreResult store(DocumentKind kind, InputStream pdf) {
    Objects.requireNonNull(kind, "kind");
    Objects.requireNonNull(pdf, "pdf");
    Path temp = null;
    try {
      byte[] head = pdf.readNBytes(PDF_MAGIC.length);
      if (!Arrays.equals(head, PDF_MAGIC)) {
        return rejected(RejectionReason.NOT_A_PDF);
      }
      temp = files.createTemp();
      Optional<Upload> upload = copyWithinLimit(head, pdf, temp);
      if (upload.isEmpty()) {
        return rejected(RejectionReason.FILE_TOO_LARGE);
      }
      Optional<DocumentRow> existing = repository.findBySha256(upload.get().sha256());
      if (existing.isPresent()) {
        restoreIfMissing(existing.get(), temp);
        return reuse(existing.get().document(), kind);
      }
      return switch (inspector.inspect(temp)) {
        case PdfInspection.Refused refused -> rejected(refused.reason());
        case PdfInspection.Accepted accepted -> keep(kind, upload.get(), accepted, temp);
      };
    } catch (IOException | DataAccessException e) {
      // Neither the message nor the cause is kept: both can hold a path or SQL.
      throw new DocumentStorageException(
          "upload could not be stored errorType=" + e.getClass().getSimpleName());
    } finally {
      if (temp != null) {
        files.discardTemp(temp);
      }
    }
  }

  @Override
  public Optional<StoredDocument> find(UUID documentId) {
    Objects.requireNonNull(documentId, "documentId");
    try {
      return repository.findById(documentId);
    } catch (DataAccessException e) {
      throw new DocumentStorageException(
          "document could not be read errorType=" + e.getClass().getSimpleName());
    }
  }

  @Override
  public Optional<InputStream> open(UUID documentId) {
    Objects.requireNonNull(documentId, "documentId");
    Optional<DocumentRow> row;
    try {
      row = repository.findRowById(documentId);
    } catch (DataAccessException e) {
      throw new DocumentStorageException(
          "document could not be read errorType=" + e.getClass().getSimpleName());
    }
    if (row.isEmpty()) {
      return Optional.empty();
    }
    try {
      return Optional.of(files.open(row.get().storageName()));
    } catch (IOException e) {
      // Neither the message nor the cause is kept: both can hold the path or the storage name.
      throw new DocumentStorageException(
          "document file could not be read errorType=" + e.getClass().getSimpleName());
    }
  }

  @Override
  public UploadLimits limits() {
    return limits;
  }

  /** The bytes match the row's hash, so the verified upload can stand in for a lost file. */
  private void restoreIfMissing(DocumentRow row, Path temp) throws IOException {
    if (!files.exists(row.storageName())) {
      files.restore(temp, row.storageName());
      log.warn("stored file was missing and is restored documentId={}", row.document().id());
    }
  }

  private StoreResult keep(
      DocumentKind kind, Upload upload, PdfInspection.Accepted accepted, Path temp)
      throws IOException {
    StoredDocument document =
        new StoredDocument(
            UUID.randomUUID(), kind, upload.sha256(), upload.bytes(), accepted.pageCount(), true);
    String storageName = files.commit(temp);
    try {
      repository.insert(document, storageName, clock.instant().truncatedTo(ChronoUnit.MICROS));
    } catch (DuplicateKeyException e) {
      // A concurrent upload of the same file won the unique constraint; use its row.
      files.discardStored(storageName);
      return reuse(repository.findBySha256(upload.sha256()).orElseThrow(() -> e).document(), kind);
    } catch (RuntimeException e) {
      files.discardStored(storageName);
      throw e;
    }
    log.info("document stored documentId={} kind={}", document.id(), kind.code());
    return new StoreResult.Stored(document);
  }

  private static StoreResult reuse(StoredDocument existing, DocumentKind kind) {
    if (existing.kind() != kind) {
      log.info("upload kind conflict documentId={}", existing.id());
      return new StoreResult.KindConflict(existing.id());
    }
    return new StoreResult.Stored(existing);
  }

  private static StoreResult rejected(RejectionReason reason) {
    log.info("upload rejected code={}", reason.code());
    return new StoreResult.Rejected(reason);
  }

  /** Copies the stream to the file; empty when it is longer than the limit. */
  private Optional<Upload> copyWithinLimit(byte[] head, InputStream in, Path temp)
      throws IOException {
    MessageDigest digest = sha256();
    long total = head.length;
    try (OutputStream out = new DigestOutputStream(Files.newOutputStream(temp), digest)) {
      out.write(head);
      byte[] buffer = new byte[BUFFER];
      int read;
      while ((read = in.read(buffer)) != -1) {
        total += read;
        if (total > limits.maxBytes()) {
          return Optional.empty();
        }
        out.write(buffer, 0, read);
      }
    }
    return Optional.of(new Upload(HexFormat.of().formatHex(digest.digest()), total));
  }

  private static MessageDigest sha256() {
    try {
      return MessageDigest.getInstance("SHA-256");
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException("SHA-256 is required by every Java runtime", e);
    }
  }

  private record Upload(String sha256, long bytes) {}
}
