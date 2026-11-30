package app.cairn.documents;

/**
 * Thrown when an upload cannot be read or written for a reason that is not the file's fault. The
 * underlying error is named by type only, since its message can hold a path.
 */
public final class DocumentStorageException extends DocumentException {

  private static final long serialVersionUID = 1L;

  public DocumentStorageException(String message) {
    super(message);
  }
}
