package app.cairn.web.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.web.firewall.RequestRejectedException;

/** The handler answers itself. It must not call sendError, which would skip the headers. */
class ProblemRequestRejectedHandlerTest {

  private final ProblemRequestRejectedHandler handler = new ProblemRequestRejectedHandler();

  @Test
  void rejectedRequestGets400WithTheFourHeadersAndNoSendError() throws IOException {
    MockHttpServletResponse response = handle("localhost");

    assertThat(response.getStatus()).isEqualTo(400);
    assertThat(response.getErrorMessage()).isNull();
    assertThat(response.getContentType()).startsWith("application/problem+json");
    assertThat(response.getContentAsString())
        .contains("\"code\":\"invalid_request\"")
        .contains("\"detail\":\"the request is not valid\"")
        .doesNotContain("/api");
    assertFourHeaders(response);
  }

  @Test
  void rejectedRequestWithAForeignHostGets421WithTheFourHeaders() throws IOException {
    MockHttpServletResponse response = handle("evil.example");

    assertThat(response.getStatus()).isEqualTo(421);
    assertThat(response.getErrorMessage()).isNull();
    assertThat(response.getContentAsString()).doesNotContain("evil");
    assertFourHeaders(response);
  }

  private MockHttpServletResponse handle(String host) throws IOException {
    MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/jobs;x=1/abc");
    request.addHeader("Host", host);
    MockHttpServletResponse response = new MockHttpServletResponse();
    handler.handle(request, response, new RequestRejectedException("rejected"));
    return response;
  }

  private static void assertFourHeaders(MockHttpServletResponse response) {
    assertThat(response.getHeader("X-Content-Type-Options")).isEqualTo("nosniff");
    assertThat(response.getHeader("X-Frame-Options")).isEqualTo("DENY");
    assertThat(response.getHeader("Referrer-Policy")).isEqualTo("no-referrer");
    assertThat(response.getHeader("Content-Security-Policy"))
        .isEqualTo(SecurityConfiguration.CONTENT_SECURITY_POLICY);
  }
}
