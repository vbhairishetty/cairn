package app.cairn.web.internal;

import app.cairn.documents.DocumentStore;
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
import org.springframework.web.multipart.MultipartException;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

/**
 * Turns every error into a problem detail with a {@code code}. Details are fixed text, never an
 * exception message, path or document text.
 */
@RestControllerAdvice
class ApiExceptionHandler extends ResponseEntityExceptionHandler {

  private static final Logger log = LoggerFactory.getLogger(ApiExceptionHandler.class);

  private final DocumentStore documents;

  ApiExceptionHandler(DocumentStore documents) {
    this.documents = documents;
  }

  /** Spring raises this when the multipart body passes the configured size limit. */
  @Override
  protected ResponseEntity<Object> handleMaxUploadSizeExceededException(
      MaxUploadSizeExceededException ex,
      HttpHeaders headers,
      HttpStatusCode status,
      WebRequest request) {
    return ResponseEntity.status(HttpStatus.CONTENT_TOO_LARGE)
        .body(Problems.fileTooLarge(documents.limits()));
  }

  /** Adds a code to the problem details Spring builds for standard MVC errors. */
  @Override
  protected ResponseEntity<Object> handleExceptionInternal(
      Exception ex, Object body, HttpHeaders headers, HttpStatusCode status, WebRequest request) {
    ResponseEntity<Object> response =
        super.handleExceptionInternal(ex, body, headers, status, request);
    if (response != null && response.getBody() instanceof ProblemDetail problem) {
      problem.setProperty(Problems.CODE, Problems.codeFor(response.getStatusCode()));
      // Spring's own text can quote the path or the content type the client sent.
      problem.setDetail(Problems.detailFor(response.getStatusCode()));
      Problems.withoutRequestPath(problem);
    }
    return response;
  }

  /** A body that is not valid multipart, such as one cut short, is the client's error. */
  @ExceptionHandler(MultipartException.class)
  ResponseEntity<ProblemDetail> unreadableMultipart(MultipartException ex) {
    log.info("multipart body unreadable");
    return Problems.response(
        HttpStatus.BAD_REQUEST, Problems.INVALID_REQUEST, "the multipart body could not be read");
  }

  /**
   * Last resort. An Error thrown by a handler (OutOfMemoryError included) reaches here wrapped by
   * the dispatcher, so it too becomes a 500 problem detail.
   */
  @ExceptionHandler(Exception.class)
  ResponseEntity<ProblemDetail> unexpected(Exception ex) {
    // The message may quote a path or document text, so only the type is logged.
    log.error("request failed errorType={}", rootCause(ex).getClass().getName());
    return Problems.response(
        HttpStatus.INTERNAL_SERVER_ERROR, Problems.INTERNAL_ERROR, "the request failed");
  }

  private static Throwable rootCause(Throwable error) {
    // Bounded depth guards against a cause chain that loops.
    Throwable cause = error;
    for (int depth = 0; depth < 16 && cause.getCause() != null; depth++) {
      cause = cause.getCause();
    }
    return cause;
  }
}
