package app.cairn.web.internal;

import static org.assertj.core.api.Assertions.assertThat;

import app.cairn.CairnApplication;
import app.cairn.TestcontainersConfiguration;
import com.jayway.jsonpath.JsonPath;
import java.io.IOException;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;

/**
 * TM-11: DNS rebinding. A browser that was tricked into resolving an attacker's name to 127.0.0.1
 * still sends the attacker's name as Host, so the server refuses any Host that is not localhost,
 * 127.0.0.1 or [::1]. The check runs on the real server, before CSRF and before any controller.
 */
@SpringBootTest(
    classes = CairnApplication.class,
    webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = "cairn.jobs.worker-enabled=false")
@Import(TestcontainersConfiguration.class)
@ExtendWith(OutputCaptureExtension.class)
class HostHeaderSecurityTest {

  private static final String JOB = "/api/v1/jobs/00000000-0000-0000-0000-000000000001";

  private static final int ANSWER_TIMEOUT_MILLIS = 5_000;

  @LocalServerPort private int port;

  static Stream<Arguments> allowedHosts() {
    return Stream.of(
            "localhost",
            "localhost:8080",
            "LocalHost:8080",
            "LOCALHOST",
            "127.0.0.1",
            "127.0.0.1:65535",
            "[::1]",
            "[::1]:8080")
        .map(Arguments::of);
  }

  /** Host values for a name that is not loopback: 421 Misdirected Request. */
  static Stream<Arguments> foreignHosts() {
    return Stream.of(
            "evil.example",
            "evil.example:8080",
            "192.168.1.5",
            "0.0.0.0",
            "127.0.0.2",
            "127.1",
            "localhost.evil.example",
            "localhost.evil.example:8080",
            "127.0.0.1.evil.example",
            "evil.example.localhost.evil.example",
            "localhost.",
            "xlocalhost",
            "[::2]",
            "[::ffff:127.0.0.1]")
        .map(Arguments::of);
  }

  /** Host values our filter finds malformed: 400 problem detail. */
  static Stream<Arguments> malformedHosts() {
    return Stream.of("localhost:", "localhost:0", "localhost:65536", "localhost:1234567", "[::1]:")
        .map(Arguments::of);
  }

  /** Host values the container itself refuses with a 400 before any filter runs. */
  static Stream<Arguments> containerRefusedHosts() {
    return Stream.of(
            "localhost:evil",
            "localhost:80:80",
            "::1",
            "[::1",
            "[::1]x",
            "[::1].evil.example",
            "user@localhost",
            "localhost@evil.example",
            "localhost, evil.example")
        .map(Arguments::of);
  }

  @ParameterizedTest(name = "Host: {0}")
  @MethodSource("allowedHosts")
  void loopbackHostsReachTheController(String host) throws IOException {
    RawHttp.Response job =
        RawHttp.send(port, RawHttp.request("GET " + JOB + " HTTP/1.1", "Host: " + host));
    RawHttp.Response csrf =
        RawHttp.send(port, RawHttp.request("GET /api/v1/csrf HTTP/1.1", "Host: " + host));

    assertThat(job.status()).as("unknown job reaches the controller").isEqualTo(404);
    assertThat(csrf.status()).isEqualTo(200);
  }

  /** Every foreign host on each API path, including a state-changing one. */
  static Stream<Arguments> foreignHostsOnEachPath() {
    return foreignHosts()
        .map(arguments -> (String) arguments.get()[0])
        .flatMap(host ->
            Stream.of(
                Arguments.of(host, "GET " + JOB + " HTTP/1.1", "Content-Length: 0"),
                Arguments.of(host, "GET /api/v1/documents HTTP/1.1", "Content-Length: 0"),
                Arguments.of(host, "GET /api/v1/csrf HTTP/1.1", "Content-Length: 0"),
                Arguments.of(host, "POST /api/v1/documents HTTP/1.1", "Content-Length: 0")));
  }

  @ParameterizedTest(name = "Host: {0}, {1}")
  @MethodSource("foreignHostsOnEachPath")
  void foreignHostIsRefusedWith421OnEveryApiPath(String host, String requestLine, String length)
      throws IOException {
    RawHttp.Response response =
        RawHttp.send(port, RawHttp.request(requestLine, "Host: " + host, length));

    assertRefused(response, 421);
  }

  @ParameterizedTest(name = "Host: {0}")
  @MethodSource("malformedHosts")
  void malformedHostIsRefusedWith400(String host) throws IOException {
    RawHttp.Response response =
        RawHttp.send(port, RawHttp.request("GET " + JOB + " HTTP/1.1", "Host: " + host));

    assertRefused(response, 400);
  }

  @ParameterizedTest(name = "Host: {0}")
  @MethodSource("containerRefusedHosts")
  void hostTheContainerRejectsNeverReachesTheController(String host) throws IOException {
    RawHttp.Response response =
        RawHttp.send(port, RawHttp.request("GET " + JOB + " HTTP/1.1", "Host: " + host));

    assertThat(response.status()).isEqualTo(400);
  }

  @Test
  void emptyHostIsRefusedWith400() throws IOException {
    RawHttp.Response response =
        RawHttp.send(port, RawHttp.request("GET " + JOB + " HTTP/1.1", "Host:"));

    assertRefused(response, 400);
  }

  @Test
  void missingHostIsRefusedWith400() throws IOException {
    // HTTP/1.0 is the one version where the container accepts a request with no Host.
    RawHttp.Response response = RawHttp.send(port, RawHttp.request("GET " + JOB + " HTTP/1.0"));

    assertRefused(response, 400);
  }

  @Test
  void repeatedHostIsRefusedWith400EvenWhenOneIsLoopback() throws IOException {
    RawHttp.Response response =
        RawHttp.send(
            port,
            RawHttp.request("GET " + JOB + " HTTP/1.1", "Host: localhost", "Host: evil.example"));

    assertThat(response.status()).isEqualTo(400);
  }

  @Test
  void absoluteFormRequestLineWithAForeignHostIsRefusedEvenWithALoopbackHostHeader()
      throws IOException {
    RawHttp.Response response =
        RawHttp.send(
            port,
            RawHttp.request("GET http://evil.example" + JOB + " HTTP/1.1", "Host: localhost"));

    // Tomcat's own check passes this test even without the filter's server-name check; the guard
    // for that check is HostHeaderFilterTest.loopbackHeaderWithAForeignResolvedServerNameIs421.
    assertThat(response.status()).isIn(400, 421);
  }

  @Test
  void absoluteFormRequestLineWithALoopbackHostButAForeignHostHeaderIsRefused() throws IOException {
    RawHttp.Response response =
        RawHttp.send(
            port,
            RawHttp.request("GET http://localhost" + JOB + " HTTP/1.1", "Host: evil.example"));

    // Same note: HostHeaderFilterTest holds the guard for the filter's own check.
    assertThat(response.status()).isIn(400, 421);
  }

  @Test
  void invalidHostValueIsNotLoggedByTheContainer(CapturedOutput output) throws IOException {
    RawHttp.Response response =
        RawHttp.send(
            port, RawHttp.request("GET " + JOB + " HTTP/1.1", "Host: marker-7431@example"));

    assertThat(response.status()).isEqualTo(400);
    assertThat(output.getAll()).doesNotContain("marker-7431");
  }

  /**
   * Sends only the head of a PUT that declares a 50 MB urlencoded body and never sends a body byte.
   * A server that answers without reading the body replies at once; any filter that reads the body
   * first would wait for bytes that never come, and the read times out. No buffer sizes involved.
   */
  @Test
  void foreignHostPutIsRefusedWithoutWaitingForItsBody() throws IOException {
    String head =
        RawHttp.head(
            "PUT /api/v1/documents HTTP/1.1",
            "Host: evil.example",
            "Content-Type: application/x-www-form-urlencoded",
            "Content-Length: " + 50L * 1024 * 1024);

    RawHttp.Response response = RawHttp.sendHeadOnly(port, head, ANSWER_TIMEOUT_MILLIS);

    assertThat(response.status()).isEqualTo(421);
  }

  /** Same head-only request with a loopback Host: nothing before CSRF reads the body either. */
  @Test
  void loopbackPutWithoutATokenIsRefusedWithoutWaitingForItsBody() throws IOException {
    String head =
        RawHttp.head(
            "PUT /api/v1/documents HTTP/1.1",
            "Host: localhost",
            "Content-Type: application/x-www-form-urlencoded",
            "Content-Length: " + 50L * 1024 * 1024);

    RawHttp.Response response = RawHttp.sendHeadOnly(port, head, ANSWER_TIMEOUT_MILLIS);

    assertThat(response.status()).isEqualTo(403);
    assertThat((String) JsonPath.read(response.body(), "$.code")).isEqualTo("csrf_failed");
  }

  @Test
  void malformedFormBodyOnAPutWithALoopbackHostIsAnOrdinaryCsrfRefusal(CapturedOutput output)
      throws IOException {
    String body = "a=%zz";
    RawHttp.Response response =
        RawHttp.send(
            port,
            RawHttp.request(
                    "PUT /api/v1/documents HTTP/1.1",
                    "Host: localhost",
                    "Content-Type: application/x-www-form-urlencoded",
                    "Content-Length: " + body.length())
                + body);

    assertThat(response.status()).isEqualTo(403);
    assertThat((String) JsonPath.read(response.body(), "$.code")).isEqualTo("csrf_failed");
    assertThat(output.getAll()).doesNotContain(" ERROR ").doesNotContain("\"level\":\"ERROR\"");
  }

  @Test
  void absoluteFormRequestLineWithALoopbackHostIsAllowed() throws IOException {
    RawHttp.Response response =
        RawHttp.send(
            port, RawHttp.request("GET http://[::1]:8080" + JOB + " HTTP/1.1", "Host: [::1]:8080"));

    assertThat(response.status()).isEqualTo(404);
  }

  @Test
  void hostIsCheckedBeforeCsrfSoAForeignPostIs421NotAForbidden() throws IOException {
    RawHttp.Response response =
        RawHttp.send(
            port,
            RawHttp.request(
                "POST /api/v1/documents HTTP/1.1",
                "Host: evil.example",
                "Content-Type: multipart/form-data; boundary=x",
                "Content-Length: 0"));

    assertRefused(response, 421);
  }

  private static void assertRefused(RawHttp.Response response, int status) {
    assertThat(response.status()).isEqualTo(status);
    assertThat(response.headers().get("content-type")).startsWith("application/problem+json");
    assertThat((String) JsonPath.read(response.body(), "$.code")).isEqualTo("invalid_request");
    assertThat((Integer) JsonPath.read(response.body(), "$.status")).isEqualTo(status);
    // The refused value is never echoed back.
    assertThat(response.body()).doesNotContain("evil").doesNotContain("192.168");
  }
}
