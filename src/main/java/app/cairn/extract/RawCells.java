package app.cairn.extract;

/** The raw cells extracted from documents, kept in {@code extract.raw_cell}. */
public interface RawCells {

  /**
   * Deletes every raw cell of every document, for "delete everything". Waits for any extraction
   * that is already writing, so none can commit cells afterwards for a document that is gone.
   */
  void deleteAll();
}
