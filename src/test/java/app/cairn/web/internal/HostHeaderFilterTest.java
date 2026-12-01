package app.cairn.web.internal;

import static org.assertj.core.api.Assertions.assertThat;

import app.cairn.web.internal.HostHeaderFilter.Verdict;
import jakarta.servlet.FilterChain;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

/**
 * The Host parsing and the checks the real-server test cannot reach (the container refuses first).
 */
class HostHeaderFilterTest {

  private final HostHeaderFilter filter = new HostHeaderFilter();

  @ParameterizedTest
  @ValueSource(
      strings = {
        "localhost",
        "LOCALHOST:1",
        "LocalHost:65535",
        "127.0.0.1",
        "127.0.0.1:8080",
        "[::1]",
        "[::1]:8080"
      })
  void loopbackHostsAreAllowed(String host) {
    assertThat(HostHeaderFilter.check(host)).isEqualTo(Verdict.ALLOWED);
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "evil.example",
        "evil.example:80",
        "localhost.evil.example",
        "localhost.",
        "127.0.0.1.evil.example",
        "10.0.0.1",
        "[::2]",
        "[::ffff:127.0.0.1]",
        "user@localhost",
        "localhost, evil.example"
      })
  void otherNamesAreForeign(String host) {
    assertThat(HostHeaderFilter.check(host)).isEqualTo(Verdict.FOREIGN);
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "",
        ":8080",
        "localhost:",
        "localhost:0",
        "localhost:65536",
        "localhost:99999999999999999999",
        "localhost:-1",
        "localhost:+1",
        "localhost:evil",
        "localhost:80:80",
        "::1",
        "[::1",
        "[::1]x",
        "[::1]:",
        "[::1]:x",
        "[]",
        "[::1].evil.example"
      })
  void badlyFormedValuesAreMalformed(String host) {
    assertThat(HostHeaderFilter.check(host)).isEqualTo(Verdict.MALFORMED);
  }

  @Test
  void allowedRequestReachesTheChain() throws Exception {
    MockHttpServletRequest request = request("localhost:8080");
    MockFilterChain chain = new MockFilterChain();

    filter.doFilter(request, new MockHttpServletResponse(), chain);

    assertThat(chain.getRequest()).isSameAs(request);
  }

  @Test
  void requestWithNoHostHeaderIs400AndNeverReachesTheChain() throws Exception {
    MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/csrf");
    MockFilterChain chain = new MockFilterChain();
    MockHttpServletResponse response = new MockHttpServletResponse();

    filter.doFilter(request, response, chain);

    assertThat(response.getStatus()).isEqualTo(400);
    assertThat(chain.getRequest()).isNull();
  }

  @Test
  void twoHostHeadersAreRefusedEvenWhenBothAreLoopback() throws Exception {
    MockHttpServletRequest request = request("localhost");
    request.addHeader("Host", "127.0.0.1");
    MockFilterChain chain = new MockFilterChain();
    MockHttpServletResponse response = new MockHttpServletResponse();

    filter.doFilter(request, response, chain);

    assertThat(response.getStatus()).isEqualTo(400);
    assertThat(chain.getRequest()).isNull();
  }

  @Test
  void loopbackHeaderWithAForeignResolvedServerNameIs421() throws Exception {
    // For an absolute-form request line the container resolves the name from the line.
    HttpServletRequest request =
        new HttpServletRequestWrapper(request("localhost")) {
          @Override
          public String getServerName() {
            return "evil.example";
          }
        };
    MockFilterChain chain = new MockFilterChain();
    MockHttpServletResponse response = new MockHttpServletResponse();

    filter.doFilter(request, response, chain);

    assertThat(response.getStatus()).isEqualTo(421);
    assertThat(chain.getRequest()).isNull();
  }

  @Test
  void foreignHostResponseIsAProblemDetailThatDoesNotEchoTheValue() throws Exception {
    MockHttpServletRequest request = request("evil.example:8080");
    MockHttpServletResponse response = new MockHttpServletResponse();
    FilterChain chain = new MockFilterChain();

    filter.doFilter(request, response, chain);

    assertThat(response.getStatus()).isEqualTo(421);
    assertThat(response.getContentType()).startsWith("application/problem+json");
    assertThat(response.getContentAsString())
        .contains("\"code\":\"invalid_request\"")
        .doesNotContain("evil");
  }

  private static MockHttpServletRequest request(String host) {
    MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/csrf");
    request.addHeader("Host", host);
    return request;
  }
}
