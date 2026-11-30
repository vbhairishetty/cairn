package app.cairn.web.internal;

import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;

/** RFC 9457 problem details with a stable {@code code} property and no internals. */
final class Problems {

  static final String CODE = "code";
  static final String INVALID_REQUEST = "invalid_request";
  static final String INTERNAL_ERROR = "internal_error";

  private Problems() {}

  static ProblemDetail problem(HttpStatus status, String code, String detail) {
    ProblemDetail problem = ProblemDetail.forStatusAndDetail(status, detail);
    problem.setProperty(CODE, code);
    return problem;
  }

  static ResponseEntity<ProblemDetail> response(HttpStatus status, String code, String detail) {
    return ResponseEntity.status(status).body(problem(status, code, detail));
  }
}
