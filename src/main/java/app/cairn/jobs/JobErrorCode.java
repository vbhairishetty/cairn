package app.cairn.jobs;

/**
 * Why a job attempt failed. Only {@link #INTERNAL_ERROR} can be fixed by a retry; the others fail
 * the job at once (design section 8).
 */
public enum JobErrorCode {
  NEEDS_OCR("needs_ocr", false),
  NOT_AN_SBC("not_an_sbc", false),
  TOO_MANY_PAGES("too_many_pages", false),
  ENCRYPTED_PDF("encrypted_pdf", false),
  PARSE_TIMEOUT("parse_timeout", false),
  DECOMPRESSION_LIMIT("decompression_limit", false),
  INTERNAL_ERROR("internal_error", true);

  private final String code;
  private final boolean retryable;

  JobErrorCode(String code, boolean retryable) {
    this.code = code;
    this.retryable = retryable;
  }

  /** Returns the value stored in {@code jobs.job.last_error_code} and shown by the API. */
  public String code() {
    return code;
  }

  /** Returns true when another attempt could succeed. */
  public boolean retryable() {
    return retryable;
  }

  /** Returns the error code stored under the given code, or throws for an unknown code. */
  public static JobErrorCode fromCode(String code) {
    for (JobErrorCode errorCode : values()) {
      if (errorCode.code.equals(code)) {
        return errorCode;
      }
    }
    throw new IllegalArgumentException("unknown job error code");
  }
}
