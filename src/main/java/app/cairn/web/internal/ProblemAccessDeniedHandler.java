package app.cairn.web.internal;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import org.springframework.http.MediaType;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.web.access.AccessDeniedHandler;
import org.springframework.security.web.csrf.CsrfException;

/**
 * Writes a 403 problem detail when Spring Security refuses a request. Every request is allowed, so
 * in practice this is a missing or wrong CSRF token. The body is fixed text.
 */
final class ProblemAccessDeniedHandler implements AccessDeniedHandler {

  private static final String CSRF_FAILED =
      """
      {"type":"about:blank","title":"Forbidden","status":403,\
      "detail":"the CSRF token is missing or wrong","code":"csrf_failed"}\
      """;
  private static final String FORBIDDEN =
      """
      {"type":"about:blank","title":"Forbidden","status":403,\
      "detail":"the request is not allowed","code":"forbidden"}\
      """;

  @Override
  public void handle(
      HttpServletRequest request, HttpServletResponse response, AccessDeniedException denied)
      throws IOException {
    if (response.isCommitted()) {
      return;
    }
    response.setStatus(HttpServletResponse.SC_FORBIDDEN);
    response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
    response.setCharacterEncoding(StandardCharsets.UTF_8.name());
    response.getWriter().write(denied instanceof CsrfException ? CSRF_FAILED : FORBIDDEN);
  }
}
