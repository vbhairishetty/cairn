package app.cairn.extract.internal;

/**
 * The isolated extractor could not produce a trusted result: the child could not start, the copy
 * failed, the output broke the grammar or a cap, or the child ended in an unexplained way. The
 * worker retries it as {@code internal_error}. The message is fixed; there is never a cause and
 * suppressed exceptions are dropped, since either could quote document text or a file name.
 */
final class ExtractionFailedException extends ExtractionException {

  private static final long serialVersionUID = 1L;

  static final String MESSAGE = "text extraction failed";

  ExtractionFailedException() {
    super(MESSAGE, false);
  }
}
