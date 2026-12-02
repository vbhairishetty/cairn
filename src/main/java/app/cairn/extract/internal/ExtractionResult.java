package app.cairn.extract.internal;

import app.cairn.jobs.JobErrorCode;
import java.util.EnumSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/** What an extractor made of a document: its cells, or a refusal with a non-retryable code. */
sealed interface ExtractionResult {

  /** The cells found in the document. */
  record Cells(List<ExtractedCell> cells) implements ExtractionResult {
    public Cells {
      cells = List.copyOf(cells);
    }
  }

  /** The document cannot be extracted, for a reason a retry would not fix. */
  record Refused(JobErrorCode code) implements ExtractionResult {

    private static final Set<JobErrorCode> REFUSALS =
        EnumSet.of(
            JobErrorCode.NEEDS_OCR,
            JobErrorCode.NOT_AN_SBC,
            JobErrorCode.ENCRYPTED_PDF,
            JobErrorCode.TOO_MANY_PAGES,
            JobErrorCode.DECOMPRESSION_LIMIT,
            JobErrorCode.PARSE_TIMEOUT);

    public Refused {
      Objects.requireNonNull(code, "code");
      if (!REFUSALS.contains(code)) {
        throw new IllegalArgumentException("not a refusal code: " + code.code());
      }
    }
  }
}
