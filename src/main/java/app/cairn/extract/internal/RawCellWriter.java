package app.cairn.extract.internal;

import app.cairn.documents.DocumentStore;
import app.cairn.extract.CellsExtracted;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Owns the transaction that replaces a document's cells, as its own bean so the handler's call goes
 * through the transaction proxy.
 */
@Component
class RawCellWriter {

  static final Duration LOCK_WAIT = Duration.ofSeconds(30);

  private final RawCellRepository cells;
  private final DocumentStore documents;
  private final ApplicationEventPublisher events;

  RawCellWriter(
      RawCellRepository cells, DocumentStore documents, ApplicationEventPublisher events) {
    this.cells = cells;
    this.documents = documents;
    this.events = events;
  }

  /**
   * Replaces the document's cells with these and publishes {@link CellsExtracted} to the
   * synchronous listeners, all in one transaction. Returns false, having written and published
   * nothing, when the document no longer exists. Anything a listener throws rolls everything back.
   */
  // READ COMMITTED whatever the session default: the re-check after the locks must see a document
  // deleted while this transaction waited, which a snapshot taken before the wait would not.
  @Transactional(isolation = Isolation.READ_COMMITTED)
  public boolean replace(UUID documentId, List<ExtractedCell> extracted) {
    cells.limitLockWait(LOCK_WAIT);
    // Shared with other writers, exclusive with deleteAll(): a writer past the re-check below
    // finishes before delete-everything removes the cells.
    cells.lockWritersShared();
    // A timed-out call and its retry for the same document commit one after the other.
    cells.lockDocument(documentId);
    if (documents.find(documentId).isEmpty()) {
      return false;
    }
    cells.deleteByDocument(documentId);
    cells.insert(documentId, extracted);
    events.publishEvent(new CellsExtracted(documentId));
    // The worker interrupts a call it timed out or stopped; do not commit for a job it has already
    // recorded.
    if (Thread.currentThread().isInterrupted()) {
      throw new ExtractionException("interrupted before commit");
    }
    return true;
  }
}
