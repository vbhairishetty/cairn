package app.cairn.documents;

import java.io.InputStream;
import java.util.Optional;
import java.util.UUID;

/** Stores uploaded PDFs under generated names and deduplicates them by SHA-256. */
public interface DocumentStore {

  /**
   * Checks the upload limits, then stores the PDF or returns the document that already has the same
   * SHA-256. The stream is read at most once and not closed.
   *
   * @throws DocumentStorageException when the file or database cannot be read or written
   */
  StoreResult store(DocumentKind kind, InputStream pdf);

  /**
   * Returns the document with the id, or empty when none exists.
   *
   * @throws DocumentStorageException when the database cannot be read
   */
  Optional<StoredDocument> find(UUID documentId);

  /** Returns the size and page limits uploads are checked against. */
  UploadLimits limits();
}
