package app.cairn.documents;

import java.util.Optional;

/** What an uploaded document is. The code is stored in {@code documents.document.kind}. */
public enum DocumentKind {
  SBC("sbc"),
  DENTAL("dental"),
  VISION("vision"),
  BROCHURE("brochure");

  private final String code;

  DocumentKind(String code) {
    this.code = code;
  }

  /** Returns the value stored in the database and accepted by the API. */
  public String code() {
    return code;
  }

  /** Returns the kind with the given code, or empty for an unknown or null code. */
  public static Optional<DocumentKind> fromCode(String code) {
    for (DocumentKind kind : values()) {
      if (kind.code.equals(code)) {
        return Optional.of(kind);
      }
    }
    return Optional.empty();
  }
}
