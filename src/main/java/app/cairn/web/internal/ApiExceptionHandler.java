package app.cairn.web.internal;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

/**
 * Turns every error into a problem detail with a {@code code}. Details are fixed text, never an
 * exception message, path or document text.
 */
@RestControllerAdvice
class ApiExceptionHandler extends ResponseEntityExceptionHandler {

  private static final Logger log = LoggerFactory.getLogger(ApiExceptionHandler.class);

  /** Spring raises this when the multipart body passes the configured size limit. */
  @Override
  protected ResponseEntity<Object> handleMaxUploadSizeExceededException(
      MaxUploadSizeExceededException ex,
      HttpHeaders headers,
      HttpStatusCode status,
      WebRequest request) {
    return ResponseEntity.status(HttpStatus.CONTENT_TOO_LARGE)
        .body(
            Problems.problem(
                HttpStatus.CONTENT_TOO_LARGE, "file_too_large", "the file is larger than 10 MB"));
  }

  /** Adds a code to the problem details Spring builds for standard MVC errors. */
  @Override
  protected ResponseEntity<Object> handleExceptionInternal(
      Exception ex, Object body, HttpHeaders headers, HttpStatusCode status, WebRequest request) {
    ResponseEntity<Object> response =
        super.handleExceptionInternal(ex, body, headers, status, request);
    if (response != null && response.getBody() instanceof ProblemDetail problem) {
      problem.setProperty(Problems.CODE, codeFor(response.getStatusCode()));
    }
    return response;
  }

  @ExceptionHandler(Exception.class)
  ResponseEntity<ProblemDetail> unexpected(Exception ex) {
    // The message may quote a path or document text, so only the type is logged.
    log.error("request failed errorType={}", ex.getClass().getName());
    return Problems.response(
        HttpStatus.INTERNAL_SERVER_ERROR, Problems.INTERNAL_ERROR, "the request failed");
  }

  private static String codeFor(HttpStatusCode status) {
    if (status.value() == HttpStatus.NOT_FOUND.value()) {
      return "not_found";
    }
    if (status.value() == HttpStatus.CONTENT_TOO_LARGE.value()) {
      return "file_too_large";
    }
    return status.is4xxClientError() ? Problems.INVALID_REQUEST : Problems.INTERNAL_ERROR;
  }
}
