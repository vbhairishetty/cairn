package app.cairn.web.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import app.cairn.CairnApplication;
import app.cairn.TestcontainersConfiguration;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

/**
 * Every response carries the security headers, errors and refusals included (TM-19 for the CSP).
 */
@SpringBootTest(classes = CairnApplication.class, properties = "cairn.jobs.worker-enabled=false")
@Import(TestcontainersConfiguration.class)
class SecurityHeadersApiTest {

  private static final List<String> SELF_ONLY =
      List.of("default-src", "script-src", "style-src", "font-src", "img-src", "connect-src");

  @Autowired private WebApplicationContext context;

  private MockMvc mvc;

  @BeforeEach
  void setUp() {
    mvc =
        MockMvcBuilders.webAppContextSetup(context)
            // The app registers the Host check as a servlet filter; MockMvc needs it added.
            .addFilters(new HostHeaderFilter())
            .apply(springSecurity())
            .build();
  }

  static Stream<Arguments> responses() {
    String job = "/api/v1/jobs/00000000-0000-0000-0000-000000000001";
    return Stream.of(
        Arguments.argumentSet("200", get("/api/v1/csrf").header(HttpHeaders.HOST, "localhost")),
        Arguments.argumentSet("404", get(job).header(HttpHeaders.HOST, "localhost")),
        Arguments.argumentSet(
            "400 bad id", get("/api/v1/jobs/not-a-uuid").header(HttpHeaders.HOST, "localhost")),
        Arguments.argumentSet(
            "403 no token", post("/api/v1/documents").header(HttpHeaders.HOST, "localhost")),
        Arguments.argumentSet(
            "421 foreign host", get(job).header(HttpHeaders.HOST, "evil.example")),
        Arguments.argumentSet("400 no host", get(job)));
  }

  @ParameterizedTest
  @MethodSource("responses")
  void everyResponseHasTheFourSecurityHeaders(MockHttpServletRequestBuilder request)
      throws Exception {
    MockHttpServletResponse response = mvc.perform(request).andReturn().getResponse();

    assertThat(response.getHeader("X-Content-Type-Options")).isEqualTo("nosniff");
    assertThat(response.getHeader("X-Frame-Options")).isEqualTo("DENY");
    assertThat(response.getHeader("Referrer-Policy")).isEqualTo("no-referrer");
    assertThat(response.getHeader("Content-Security-Policy")).isNotBlank();
  }

  @ParameterizedTest
  @MethodSource("responses")
  void policyNamesOnlySelfForEveryFetchDirective(MockHttpServletRequestBuilder request)
      throws Exception {
    String policy =
        mvc.perform(request).andReturn().getResponse().getHeader("Content-Security-Policy");

    Map<String, List<String>> directives = directives(policy);
    assertThat(directives.keySet()).containsAll(SELF_ONLY);
    assertThat(SELF_ONLY)
        .allSatisfy(name -> assertThat(directives.get(name)).containsExactly("'self'"));
  }

  @Test
  void policyAllowsNoInlineScriptAndNoEval() throws Exception {
    String policy =
        mvc.perform(get("/api/v1/csrf").header(HttpHeaders.HOST, "localhost"))
            .andReturn()
            .getResponse()
            .getHeader("Content-Security-Policy");

    assertThat(policy)
        .doesNotContain("unsafe-inline")
        .doesNotContain("unsafe-eval")
        .doesNotContain("http:")
        .doesNotContain("https:")
        .doesNotContain("*")
        .doesNotContain("data:");
  }

  private static Map<String, List<String>> directives(String policy) {
    return Arrays.stream(policy.split(";"))
        .map(String::trim)
        .filter(part -> !part.isEmpty())
        .map(part -> part.split("\\s+"))
        .collect(
            Collectors.toMap(
                parts -> parts[0],
                parts -> List.of(Arrays.copyOfRange(parts, 1, parts.length)),
                (first, second) -> first));
  }
}
