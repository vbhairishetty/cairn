package app.cairn.documents.internal;

import app.cairn.documents.RejectionReason;
import java.util.Objects;

/** Result of opening a PDF and counting its pages. */
sealed interface PdfInspection {

  /** The PDF opened, is not encrypted, and has between 1 and the page limit pages. */
  record Accepted(int pageCount) implements PdfInspection {}

  /** The PDF breaks a limit or cannot be read. */
  record Refused(RejectionReason reason) implements PdfInspection {
    public Refused {
      Objects.requireNonNull(reason, "reason");
    }
  }
}
