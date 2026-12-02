package app.cairn.web.internal;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.security.web.firewall.RequestRejectedException;
import org.springframework.security.web.firewall.RequestRejectedHandler;

/**
 * Answers a request the firewall rejects (semicolons, dot segments, double slashes and the like).
 * Spring's default calls sendError, which forwards to the error dispatch, where neither the Host
 * check nor the header writer runs. This writes the answer itself: a 421 when the Host is not this
 * machine, otherwise a fixed 400 problem detail, with the four security headers. The rejected path
 * and the exception message are never logged or echoed.
 */
final class ProblemRequestRejectedHandler implements RequestRejectedHandler {

  private static final Logger log = LoggerFactory.getLogger(ProblemRequestRejectedHandler.class);

  private static final String BAD_REQUEST =
      """
      {"type":"about:blank","title":"Bad Request","status":400,\
      "detail":"the request is not valid","code":"invalid_request"}\
      """;

  @Override
  public void handle(
      HttpServletRequest request, HttpServletResponse response, RequestRejectedException rejected)
      throws IOException {
    ResponseHardening.addSecurityHeaders(response);
    HostHeaderFilter.Verdict host = HostHeaderFilter.verdict(request);
    if (host != HostHeaderFilter.Verdict.ALLOWED) {
      HostHeaderFilter.refuse(response, host);
      return;
    }
    log.info("request rejected by the firewall");
    response.setStatus(HttpServletResponse.SC_BAD_REQUEST);
    response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
    response.setCharacterEncoding(StandardCharsets.UTF_8.name());
    response.getWriter().write(BAD_REQUEST);
  }
}
