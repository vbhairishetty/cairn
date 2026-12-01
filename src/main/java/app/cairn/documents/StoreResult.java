package app.cairn.documents;

import java.util.Objects;
import java.util.UUID;

/** Outcome of {@link DocumentStore#store}. A refused upload is a result, not an exception. */
public sealed interface StoreResult {

  /** The file is stored, either by this call or by an earlier upload of the same file. */
  record Stored(StoredDocument document) implements StoreResult {
    public Stored {
      Objects.requireNonNull(document, "document");
    }
  }

  /** The file was refused; nothing was kept. */
  record Rejected(RejectionReason reason) implements StoreResult {
    public Rejected {
      Objects.requireNonNull(reason, "reason");
    }
  }

  /** The same file was stored before with another kind; nothing new was kept. */
  record KindConflict(UUID existingDocumentId) implements StoreResult {
    public KindConflict {
      Objects.requireNonNull(existingDocumentId, "existingDocumentId");
    }
  }
}
