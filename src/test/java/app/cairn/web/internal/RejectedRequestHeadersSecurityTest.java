package app.cairn.web.internal;

import static org.assertj.core.api.Assertions.assertThat;

import app.cairn.CairnApplication;
import app.cairn.TestcontainersConfiguration;
import com.jayway.jsonpath.JsonPath;
import java.io.IOException;
import java.util.stream.Stream;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;

/**
 * TM-19 and TM-11 for responses the router never produces: paths the firewall rejects and methods
 * the container refuses. They carry the four security headers and a fixed problem detail, and the
 * Host check applies to them too.
 */
@SpringBootTest(
    classes = CairnApplication.class,
    webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = "cairn.jobs.worker-enabled=false")
@Import(TestcontainersConfiguration.class)
class RejectedRequestHeadersSecurityTest {

  @LocalServerPort private int port;

  /** Request line, then the status and detail expected with a loopback Host. */
  static Stream<Arguments> rejectedRequests() {
    String bad = "the request is not valid";
    return Stream.of(
        Arguments.of("GET /api/v1/jobs;x=1/abc HTTP/1.1", 400, bad),
        Arguments.of("POST /api/../api/v1/documents HTTP/1.1", 400, bad),
        Arguments.of("POST //api/v1/documents HTTP/1.1", 400, bad),
        Arguments.of("GET /./api/v1/documents HTTP/1.1", 400, bad),
        Arguments.of("GET //api/v1/csrf HTTP/1.1", 400, bad),
        Arguments.of("TRACE /api/v1/csrf HTTP/1.1", 405, "the method is not allowed here"));
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("rejectedRequests")
  void everyResponseIncludingFirewallRejectionsHasTheFourSecurityHeaders(
      String requestLine, int status, String detail) throws IOException {
    RawHttp.Response local =
        RawHttp.send(port, RawHttp.request(requestLine, "Host: localhost", "Content-Length: 0"));
    RawHttp.Response foreign =
        RawHttp.send(port, RawHttp.request(requestLine, "Host: evil.example", "Content-Length: 0"));

    assertFixedProblem(local, status, detail);
    assertFixedProblem(foreign, 421, "the Host header is not allowed");
    assertThat(foreign.body()).doesNotContain("evil");
  }

  private static void assertFixedProblem(RawHttp.Response response, int status, String detail) {
    assertThat(response.status()).isEqualTo(status);
    assertThat(response.headers().get("x-content-type-options")).isEqualTo("nosniff");
    assertThat(response.headers().get("x-frame-options")).isEqualTo("DENY");
    assertThat(response.headers().get("referrer-policy")).isEqualTo("no-referrer");
    assertThat(response.headers().get("content-security-policy"))
        .isEqualTo(SecurityConfiguration.CONTENT_SECURITY_POLICY);
    assertThat(response.headers().get("content-type")).startsWith("application/problem+json");
    assertThat((String) JsonPath.read(response.body(), "$.code")).isEqualTo("invalid_request");
    assertThat((Integer) JsonPath.read(response.body(), "$.status")).isEqualTo(status);
    assertThat((String) JsonPath.read(response.body(), "$.detail")).isEqualTo(detail);
    assertThat(response.body()).doesNotContain("/api");
  }
}
