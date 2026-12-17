package app.cairn.engine;

/** Module base exception: an engine input was constructed out of bounds (a programmer error). */
public class EngineInputException extends RuntimeException {

  private static final long serialVersionUID = 1L;

  /** Creates the exception with a fixed message that names the input, never its value. */
  public EngineInputException(String message) {
    super(message);
  }
}
