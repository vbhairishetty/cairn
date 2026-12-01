package app.cairn.web.internal;

import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Hands the CSRF token to clients that do not read the cookie themselves, such as curl. Asking for
 * the token also makes Spring Security set the XSRF-TOKEN cookie. A client echoes the value in the
 * header named here on every state-changing request.
 */
@RestController
@RequestMapping("/api/v1/csrf")
class CsrfController {

  /** The token and the header that must carry it. */
  record CsrfResponse(String token, String headerName) {}

  @GetMapping
  CsrfResponse token(CsrfToken token) {
    return new CsrfResponse(token.getToken(), token.getHeaderName());
  }
}
