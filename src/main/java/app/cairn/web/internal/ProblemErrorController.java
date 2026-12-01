package app.cairn.web.internal;

import app.cairn.documents.DocumentStore;
import jakarta.servlet.RequestDispatcher;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.boot.webmvc.error.ErrorController;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Errors that never reach a controller (the container refusing a body, a filter calling {@code
 * sendError}) are forwarded here; they get the same problem-detail shape as every other error, with
 * no path, message or trace.
 */
@RestController
class ProblemErrorController implements ErrorController {

  private final DocumentStore documents;

  ProblemErrorController(DocumentStore documents) {
    this.documents = documents;
  }

  @RequestMapping("${server.error.path:/error}")
  ResponseEntity<ProblemDetail> error(HttpServletRequest request) {
    HttpStatus status = status(request);
    ProblemDetail problem =
        status == HttpStatus.CONTENT_TOO_LARGE
            ? Problems.fileTooLarge(documents.limits())
            : Problems.problem(status, Problems.codeFor(status), Problems.detailFor(status));
    return ResponseEntity.status(status)
        .contentType(MediaType.APPLICATION_PROBLEM_JSON)
        .body(problem);
  }

  private static HttpStatus status(HttpServletRequest request) {
    Object code = request.getAttribute(RequestDispatcher.ERROR_STATUS_CODE);
    HttpStatus status = code instanceof Integer value ? HttpStatus.resolve(value) : null;
    return status == null || !status.isError() ? HttpStatus.INTERNAL_SERVER_ERROR : status;
  }
}
