package app.cairn.extract;

import java.util.Objects;
import java.util.UUID;

/**
 * Published once per committed extraction, inside the transaction that replaced the document's raw
 * cells. Synchronous listeners run in that transaction, so one that throws rolls the cells back.
 * Carries the document id only, never cell text.
 */
public record CellsExtracted(UUID documentId) {

  public CellsExtracted {
    Objects.requireNonNull(documentId, "documentId");
  }
}
