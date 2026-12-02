package app.cairn.web.internal;

import static org.assertj.core.api.Assertions.assertThat;

import app.cairn.CairnApplication;
import app.cairn.TestcontainersConfiguration;
import app.cairn.documents.SyntheticPdfs;
import app.cairn.documents.UploadTestData;
import app.cairn.documents.UploadTestDataConfiguration;
import com.jayway.jsonpath.JsonPath;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * TM-06: a page on another site cannot change data. The token travels in a cookie the script reads
 * and must come back in the X-XSRF-TOKEN header; on /api/** nothing else counts. Runs against the
 * real server so the cookie and header behave as they do for a browser or curl.
 */
@SpringBootTest(
    classes = CairnApplication.class,
    webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = "cairn.jobs.worker-enabled=false")
@Import({TestcontainersConfiguration.class, UploadTestDataConfiguration.class})
class CsrfSecurityTest {

  private static final HttpClient HTTP =
      HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();
  private static final String BOUNDARY = "boundary" + UUID.randomUUID().toString().replace("-", "");
  private static final Path DATA_DIR = UploadTestDataConfiguration.newDataDirectory();

  @DynamicPropertySource
  static void dataDirectory(DynamicPropertyRegistry registry) {
    registry.add("cairn.documents.data-dir", DATA_DIR::toString);
  }

  @LocalServerPort private int port;
  @Autowired private UploadTestData data;

  @BeforeEach
  void startEmpty() {
    data.reset();
  }

  @Test
  void postWithoutATokenIs403CsrfFailed() throws Exception {
    HttpResponse<String> response = post("/api/v1/documents", null, null, upload(null));

    assertCsrfFailed(response);
    assertThat(data.documentCount()).isZero();
  }

  @Test
  void csrfEndpointReturnsTheTokenAndSetsItAsACookie() throws Exception {
    HttpResponse<String> response = get("/api/v1/csrf");

    assertThat(response.statusCode()).isEqualTo(200);
    assertThat(response.headers().firstValue("Content-Type").orElse(""))
        .startsWith("application/json");
    assertThat((String) JsonPath.read(response.body(), "$.headerName")).isEqualTo("X-XSRF-TOKEN");
    assertThat((String) JsonPath.read(response.body(), "$.token")).isEqualTo(cookieValue(response));
  }

  @Test
  void csrfCookieIsSameSiteStrictOnRootPathAndReadableByTheScript() throws Exception {
    HttpResponse<String> response = get("/api/v1/csrf");

    String cookie = response.headers().firstValue("Set-Cookie").orElseThrow();
    assertThat(cookie).startsWith("XSRF-TOKEN=");
    assertThat(cookie).contains("SameSite=Strict").contains("Path=/");
    assertThat(cookie).doesNotContainIgnoringCase("HttpOnly");
  }

  @Test
  void postWithTheCookieTokenEchoedInTheHeaderProceeds() throws Exception {
    String token = cookieValue(get("/api/v1/csrf"));

    HttpResponse<String> response =
        post("/api/v1/documents", "XSRF-TOKEN=" + token, token, upload(null));

    assertThat(response.statusCode()).isEqualTo(202);
    assertThat(data.documentCount()).isEqualTo(1);
  }

  @Test
  void headerThatDiffersFromTheCookieIs403() throws Exception {
    String token = cookieValue(get("/api/v1/csrf"));

    HttpResponse<String> response =
        post("/api/v1/documents", "XSRF-TOKEN=" + token, "not-the-token", upload(null));

    assertCsrfFailed(response);
  }

  @Test
  void headerWithoutTheCookieIs403() throws Exception {
    String token = cookieValue(get("/api/v1/csrf"));

    HttpResponse<String> response = post("/api/v1/documents", null, token, upload(null));

    assertCsrfFailed(response);
  }

  @Test
  void cookieWithoutTheHeaderIs403() throws Exception {
    String token = cookieValue(get("/api/v1/csrf"));

    HttpResponse<String> response =
        post("/api/v1/documents", "XSRF-TOKEN=" + token, null, upload(null));

    assertCsrfFailed(response);
  }

  @ParameterizedTest
  @ValueSource(strings = {"/api/v1/documents", "/%61pi/v1/documents", "/api/v1/documents/"})
  void tokenInAMultipartFormFieldIsNotAcceptedOnApiPaths(String path) throws Exception {
    String token = cookieValue(get("/api/v1/csrf"));

    HttpResponse<String> response = post(path, "XSRF-TOKEN=" + token, null, upload(token));

    assertCsrfFailed(response);
    assertThat(data.documentCount()).isZero();
  }

  @ParameterizedTest
  @ValueSource(strings = {"_csrf", "_xsrf", "XSRF-TOKEN"})
  void tokenInTheQueryStringIsNotAcceptedOnApiPaths(String parameter) throws Exception {
    String token = cookieValue(get("/api/v1/csrf"));

    HttpResponse<String> response =
        post(
            "/api/v1/documents?" + parameter + "=" + token,
            "XSRF-TOKEN=" + token,
            null,
            upload(null));

    assertCsrfFailed(response);
    assertThat(data.documentCount()).isZero();
  }

  private static void assertCsrfFailed(HttpResponse<String> response) {
    assertThat(response.statusCode()).isEqualTo(403);
    assertThat(response.headers().firstValue("Content-Type").orElse(""))
        .startsWith("application/problem+json");
    assertThat((String) JsonPath.read(response.body(), "$.code")).isEqualTo("csrf_failed");
  }

  private static String cookieValue(HttpResponse<String> response) {
    String cookie = response.headers().firstValue("Set-Cookie").orElseThrow();
    return cookie.substring(cookie.indexOf('=') + 1, cookie.indexOf(';'));
  }

  private HttpResponse<String> get(String path) throws IOException, InterruptedException {
    return HTTP.send(
        HttpRequest.newBuilder(uri(path)).GET().build(), HttpResponse.BodyHandlers.ofString());
  }

  private HttpResponse<String> post(String path, String cookie, String header, byte[] body)
      throws IOException, InterruptedException {
    HttpRequest.Builder request =
        HttpRequest.newBuilder(uri(path))
            .timeout(Duration.ofSeconds(30))
            .header("Content-Type", "multipart/form-data; boundary=" + BOUNDARY);
    if (cookie != null) {
      request.header("Cookie", cookie);
    }
    if (header != null) {
      request.header("X-XSRF-TOKEN", header);
    }
    return HTTP.send(
        request.POST(HttpRequest.BodyPublishers.ofByteArray(body)).build(),
        HttpResponse.BodyHandlers.ofString());
  }

  /** A multipart upload of a small synthetic PDF, with the token as a form field when given. */
  private static byte[] upload(String tokenField) throws IOException {
    ByteArrayOutputStream body = new ByteArrayOutputStream();
    if (tokenField != null) {
      body.write(field("_csrf", tokenField));
    }
    body.write(field("kind", "sbc"));
    body.write(
        ("--"
                + BOUNDARY
                + "\r\nContent-Disposition: form-data; name=\"file\"; filename=\"synthetic.pdf\""
                + "\r\nContent-Type: application/pdf\r\n\r\n")
            .getBytes(StandardCharsets.US_ASCII));
    body.write(SyntheticPdfs.withPages(1));
    body.write(("\r\n--" + BOUNDARY + "--\r\n").getBytes(StandardCharsets.US_ASCII));
    return body.toByteArray();
  }

  private static byte[] field(String name, String value) {
    return ("--"
            + BOUNDARY
            + "\r\nContent-Disposition: form-data; name=\""
            + name
            + "\"\r\n\r\n"
            + value
            + "\r\n")
        .getBytes(StandardCharsets.US_ASCII);
  }

  private URI uri(String path) {
    return URI.create("http://127.0.0.1:" + port + path);
  }
}
