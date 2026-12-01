package app.cairn.documents;

/** Why an upload was refused. Each reason has a stable code for problem details. */
public enum RejectionReason {
  FILE_TOO_LARGE("file_too_large"),
  NOT_A_PDF("not_a_pdf"),
  TOO_MANY_PAGES("too_many_pages"),
  ENCRYPTED_PDF("encrypted_pdf"),
  PARSE_TIMEOUT("parse_timeout"),
  PARSER_BUSY("parser_busy"),
  DECOMPRESSION_LIMIT("decompression_limit");

  private final String code;

  RejectionReason(String code) {
    this.code = code;
  }

  /** Returns the code shown to API clients. */
  public String code() {
    return code;
  }
}
