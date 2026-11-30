package app.cairn.documents;

import java.util.Objects;
import java.util.UUID;

/**
 * A stored document. Holds IDs and values only, never a path or document text.
 *
 * @param sha256 lowercase hex SHA-256 of the file
 * @param created true when this call stored the file, false when the same file already existed
 */
public record StoredDocument(
    UUID id, DocumentKind kind, String sha256, long bytes, int pageCount, boolean created) {

  public StoredDocument {
    Objects.requireNonNull(id, "id");
    Objects.requireNonNull(kind, "kind");
    Objects.requireNonNull(sha256, "sha256");
  }
}
