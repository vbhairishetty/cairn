package app.cairn.web.internal;

import jakarta.servlet.DispatcherType;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Covers the container's error dispatch, which the security chain skips: a method Tomcat refuses
 * (TRACE) or an error sent with {@code sendError} reaches the error controller without the header
 * writer or the Host check. This adds the four security headers and repeats the Host check, so a
 * foreign Host still gets a 421 there. Registered for ERROR dispatches only.
 */
final class ErrorDispatchFilter extends OncePerRequestFilter {

  @Override
  protected boolean shouldNotFilter(HttpServletRequest request) {
    return request.getDispatcherType() != DispatcherType.ERROR;
  }

  @Override
  protected boolean shouldNotFilterErrorDispatch() {
    return false;
  }

  @Override
  protected void doFilterInternal(
      HttpServletRequest request, HttpServletResponse response, FilterChain chain)
      throws ServletException, IOException {
    ResponseHardening.addSecurityHeaders(response);
    HostHeaderFilter.Verdict host = HostHeaderFilter.verdict(request);
    if (host != HostHeaderFilter.Verdict.ALLOWED) {
      // The response may already hold an error status set by sendError; this replaces it.
      response.reset();
      ResponseHardening.addSecurityHeaders(response);
      HostHeaderFilter.refuse(response, host);
      return;
    }
    chain.doFilter(request, response);
  }
}
