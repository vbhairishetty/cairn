package app.cairn.extract.internal;

/** Base type for extraction failures. Messages are fixed text and never carry document text. */
class ExtractionException extends RuntimeException {

  private static final long serialVersionUID = 1L;

  ExtractionException(String message) {
    super(message);
  }

  /** No cause, and suppressed exceptions are dropped when {@code enableSuppression} is false. */
  ExtractionException(String message, boolean enableSuppression) {
    super(message, null, enableSuppression, true);
  }
}
