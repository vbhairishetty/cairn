package app.cairn.extract.internal;

import java.io.InputStream;
import java.util.UUID;

/** Opens a stored PDF and returns its cells. T-019 provides the isolated implementation. */
interface CellExtractor {

  /**
   * Extracts the cells of one document. The caller closes {@code pdf}. May throw any {@link
   * RuntimeException}; the handler treats it as a retryable failure and never logs its message.
   *
   * @param documentId used for the name of a work file only
   */
  ExtractionResult extract(UUID documentId, InputStream pdf);
}
