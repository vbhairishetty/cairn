package app.cairn.web.internal;

import app.cairn.documents.UploadLimits;
import java.net.URI;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;

/** RFC 9457 problem details with a stable {@code code} property and no internals. */
final class Problems {

  static final String CODE = "code";
  static final String NOT_FOUND = "not_found";
  static final String INVALID_REQUEST = "invalid_request";
  static final String INTERNAL_ERROR = "internal_error";
  static final String FILE_TOO_LARGE = "file_too_large";

  private static final URI NO_INSTANCE = URI.create("about:blank");
  private static final long MEGABYTE = 1024L * 1024;

  private Problems() {}

  static ProblemDetail problem(HttpStatus status, String code, String detail) {
    ProblemDetail problem = ProblemDetail.forStatusAndDetail(status, detail);
    problem.setProperty(CODE, code);
    withoutRequestPath(problem);
    return problem;
  }

  /**
   * Spring fills an empty {@code instance} with the request path, which can hold what the client
   * typed. A fixed value stops that, so no problem detail echoes the path.
   */
  static void withoutRequestPath(ProblemDetail problem) {
    problem.setInstance(NO_INSTANCE);
  }

  static ResponseEntity<ProblemDetail> response(HttpStatus status, String code, String detail) {
    return ResponseEntity.status(status).body(problem(status, code, detail));
  }

  static ProblemDetail fileTooLarge(UploadLimits limits) {
    return problem(
        HttpStatus.CONTENT_TOO_LARGE,
        FILE_TOO_LARGE,
        "the file is larger than " + size(limits.maxBytes()));
  }

  /** The code for an error that has no more specific one, chosen by its status. */
  static String codeFor(HttpStatusCode status) {
    if (status.value() == HttpStatus.NOT_FOUND.value()) {
      return NOT_FOUND;
    }
    if (status.value() == HttpStatus.CONTENT_TOO_LARGE.value()) {
      return FILE_TOO_LARGE;
    }
    return status.is4xxClientError() ? INVALID_REQUEST : INTERNAL_ERROR;
  }

  /** Fixed detail text for an error with no more specific one, so no client input is echoed. */
  static String detailFor(HttpStatusCode status) {
    return switch (status.value()) {
      case 404 -> "no such resource";
      case 405 -> "the method is not allowed here";
      case 406 -> "no acceptable representation";
      case 413 -> "the request body is too large";
      case 415 -> "the content type is not supported here";
      default -> status.is4xxClientError() ? "the request is not valid" : "the request failed";
    };
  }

  static String size(long bytes) {
    return bytes % MEGABYTE == 0 ? bytes / MEGABYTE + " MB" : bytes + " bytes";
  }
}
