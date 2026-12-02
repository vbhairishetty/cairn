package app.cairn.web.internal;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Refuses a request whose Host is not this machine (TM-11, DNS rebinding). A page on another site
 * can make a browser send requests to 127.0.0.1, but the browser still sends that site's name as
 * Host. It is the first servlet filter, so it runs before every filter Spring Boot registers (none
 * reads the body: the form content filter is off), before the CSRF check and before any controller.
 *
 * <p>Exactly one Host header is required. Its name must be localhost, 127.0.0.1 or [::1] (any
 * case), with an optional port. The name Tomcat resolved for the request is checked too, because
 * for a request line in absolute form ({@code GET http://host/...}) the container uses the host in
 * the line and ignores the header. A foreign name is a 421; a missing, repeated or badly formed
 * Host is a 400. The refused value is never logged or echoed.
 */
final class HostHeaderFilter extends OncePerRequestFilter {

  private static final Logger log = LoggerFactory.getLogger(HostHeaderFilter.class);

  private static final Set<String> LOOPBACK_NAMES = Set.of("localhost", "127.0.0.1", "::1");

  private static final String FOREIGN =
      """
      {"type":"about:blank","title":"Misdirected Request","status":421,\
      "detail":"the Host header is not allowed","code":"invalid_request"}\
      """;
  private static final String MALFORMED =
      """
      {"type":"about:blank","title":"Bad Request","status":400,\
      "detail":"the Host header is missing, repeated or not valid","code":"invalid_request"}\
      """;

  /** The result of checking one Host value. */
  enum Verdict {
    ALLOWED,
    FOREIGN,
    MALFORMED
  }

  @Override
  protected void doFilterInternal(
      HttpServletRequest request, HttpServletResponse response, FilterChain chain)
      throws ServletException, IOException {
    Verdict verdict = verdict(request);
    if (verdict == Verdict.ALLOWED) {
      chain.doFilter(request, response);
      return;
    }
    refuse(response, verdict);
  }

  /** Writes the fixed problem detail for a refused Host. */
  static void refuse(HttpServletResponse response, Verdict verdict) throws IOException {
    ResponseHardening.addSecurityHeaders(response);
    log.info("request refused by the host check status={}", verdict == Verdict.FOREIGN ? 421 : 400);
    response.setStatus(verdict == Verdict.FOREIGN ? 421 : HttpServletResponse.SC_BAD_REQUEST);
    response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
    response.setCharacterEncoding(StandardCharsets.UTF_8.name());
    response.getWriter().write(verdict == Verdict.FOREIGN ? FOREIGN : MALFORMED);
  }

  /** Checks the Host header and the name the container resolved for the request. */
  static Verdict verdict(HttpServletRequest request) {
    List<String> hosts = Collections.list(request.getHeaders("Host"));
    if (hosts.size() != 1) {
      return Verdict.MALFORMED;
    }
    Verdict header = check(hosts.get(0));
    if (header != Verdict.ALLOWED) {
      return header;
    }
    return isLoopbackName(request.getServerName()) ? Verdict.ALLOWED : Verdict.FOREIGN;
  }

  /** Checks a Host header value: {@code name}, {@code name:port} or {@code [ipv6]:port}. */
  static Verdict check(String value) {
    if (value == null || value.isEmpty()) {
      return Verdict.MALFORMED;
    }
    String name;
    String port;
    if (value.startsWith("[")) {
      int close = value.indexOf(']');
      if (close < 0) {
        return Verdict.MALFORMED;
      }
      name = value.substring(1, close);
      String rest = value.substring(close + 1);
      if (!rest.isEmpty() && !rest.startsWith(":")) {
        return Verdict.MALFORMED;
      }
      port = rest.isEmpty() ? null : rest.substring(1);
    } else {
      int colon = value.indexOf(':');
      if (colon != value.lastIndexOf(':')) {
        // Two or more colons without brackets is not a valid host and port.
        return Verdict.MALFORMED;
      }
      name = colon < 0 ? value : value.substring(0, colon);
      port = colon < 0 ? null : value.substring(colon + 1);
    }
    if (name.isEmpty() || (port != null && !validPort(port))) {
      return Verdict.MALFORMED;
    }
    return isLoopbackName(name) ? Verdict.ALLOWED : Verdict.FOREIGN;
  }

  private static boolean validPort(String port) {
    if (port.isEmpty() || port.length() > 5) {
      return false;
    }
    for (int i = 0; i < port.length(); i++) {
      if (port.charAt(i) < '0' || port.charAt(i) > '9') {
        return false;
      }
    }
    int number = Integer.parseInt(port);
    return number >= 1 && number <= 65535;
  }

  private static boolean isLoopbackName(String name) {
    if (name == null) {
      return false;
    }
    String bare =
        name.startsWith("[") && name.endsWith("]") ? name.substring(1, name.length() - 1) : name;
    return LOOPBACK_NAMES.contains(bare.toLowerCase(Locale.ROOT));
  }
}
