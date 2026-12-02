package app.cairn.extract.internal;

import java.io.InputStream;
import java.util.UUID;
import org.springframework.stereotype.Component;

/**
 * Placeholder until T-019 adds the isolated extractor: every attempt fails as {@code
 * internal_error}. T-019 deletes this class and its test.
 */
@Component
class UnavailableCellExtractor implements CellExtractor {

  static final String MESSAGE = "no cell extractor is installed";

  @Override
  public ExtractionResult extract(UUID documentId, InputStream pdf) {
    throw new ExtractionException(MESSAGE);
  }
}
