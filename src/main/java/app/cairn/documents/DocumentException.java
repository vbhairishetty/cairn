package app.cairn.documents;

/** Base type for errors raised by the documents module. Messages carry no document data. */
public abstract class DocumentException extends RuntimeException {

  private static final long serialVersionUID = 1L;

  protected DocumentException(String message) {
    super(message);
  }
}
