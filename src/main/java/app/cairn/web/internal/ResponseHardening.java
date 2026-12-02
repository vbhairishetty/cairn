package app.cairn.web.internal;

import jakarta.servlet.http.HttpServletResponse;

/**
 * The four security headers, for responses Spring Security's header writer does not cover: requests
 * the firewall rejects and responses produced through the container's error dispatch. The policy
 * comes from {@link SecurityConfiguration#CONTENT_SECURITY_POLICY}, the same value the normal chain
 * sends.
 */
final class ResponseHardening {

  private ResponseHardening() {}

  static void addSecurityHeaders(HttpServletResponse response) {
    response.setHeader("Content-Security-Policy", SecurityConfiguration.CONTENT_SECURITY_POLICY);
    response.setHeader("X-Content-Type-Options", "nosniff");
    response.setHeader("X-Frame-Options", "DENY");
    response.setHeader("Referrer-Policy", "no-referrer");
  }
}
