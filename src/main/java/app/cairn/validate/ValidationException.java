package app.cairn.validate;

/**
 * Base exception of the validate module: a plan type was constructed with invalid data. This is a
 * programmer error, not a failed validation; the message names the field and never its value.
 */
public class ValidationException extends RuntimeException {

  private static final long serialVersionUID = 1L;

  /** Creates the exception with a fixed message that names the invalid field. */
  public ValidationException(String message) {
    super(message);
  }
}
