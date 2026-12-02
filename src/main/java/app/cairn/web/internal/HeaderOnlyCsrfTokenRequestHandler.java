package app.cairn.web.internal;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.security.web.csrf.CsrfTokenRequestAttributeHandler;

/**
 * Reads the CSRF token from the X-XSRF-TOKEN header only. Spring's default also accepts a {@code
 * _csrf} form field, and reading a form field means parsing the request body inside the security
 * filter. Header-only means a cross-site HTML form (which cannot set a header) never counts, and
 * the body stays untouched until the controller. Applies to /api/**; other paths keep the default.
 *
 * <p>The path is the decoded servlet path, so {@code /%61pi/...}, which the router maps to
 * /api/..., is covered too.
 */
final class HeaderOnlyCsrfTokenRequestHandler extends CsrfTokenRequestAttributeHandler {

  @Override
  public String resolveCsrfTokenValue(HttpServletRequest request, CsrfToken token) {
    if (isApiPath(request)) {
      return request.getHeader(token.getHeaderName());
    }
    return super.resolveCsrfTokenValue(request, token);
  }

  private static boolean isApiPath(HttpServletRequest request) {
    String path =
        request.getServletPath() + (request.getPathInfo() == null ? "" : request.getPathInfo());
    return path.equals("/api") || path.startsWith("/api/");
  }
}
