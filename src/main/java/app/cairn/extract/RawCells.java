package app.cairn.extract;

import java.util.List;
import java.util.UUID;

/**
 * The raw cells extracted from documents, kept in {@code extract.raw_cell}.
 *
 * <p>The two methods differ on purpose: {@link #deleteAll()} is {@code PROPAGATION_NEVER}, so it
 * refuses to run inside a caller's transaction, and {@link #forDocument(UUID)} is {@code REQUIRED},
 * so it joins the caller's transaction and sees cells that transaction has written but not yet
 * committed.
 */
public interface RawCells {

  /**
   * Deletes every raw cell of every document, for "delete everything". Waits for any extraction
   * that is already writing, so none can commit cells afterwards for a document that is gone.
   */
  void deleteAll();

  /**
   * The document's cells in (page, section, row, col) order, sections in the order of {@link
   * CellSection}. Joins the caller's transaction, or runs in its own read-only one when there is
   * none. An unknown document gives an empty list. Cell text is personal data: it is never logged.
   */
  List<RawCell> forDocument(UUID documentId);
}
