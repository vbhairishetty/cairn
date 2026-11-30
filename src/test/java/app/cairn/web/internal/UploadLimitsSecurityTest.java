package app.cairn.web.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import app.cairn.CairnApplication;
import app.cairn.TestcontainersConfiguration;
import app.cairn.documents.DocumentsTestConfiguration;
import app.cairn.documents.SyntheticPdfs;
import app.cairn.documents.UploadTestData;
import com.jayway.jsonpath.JsonPath;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.test.context.TestPropertySource;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * TM-01: hostile uploads are refused by the running server (real Tomcat, real multipart limits) and
 * leave no row, no stored file and no temporary file.
 */
@SpringBootTest(
    classes = CairnApplication.class,
    webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = "cairn.jobs.worker-enabled=false")
@Import({
  TestcontainersConfiguration.class,
  DocumentsTestConfiguration.class,
  UploadLimitsSecurityTest.CsrfProbe.class
})
class UploadLimitsSecurityTest {

  private static final int TEN_MB = 10 * 1024 * 1024;

  @LocalServerPort private int port;
  @Autowired private UploadTestData data;

  private final HttpClient http =
      HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();

  @BeforeEach
  void startEmpty() {
    data.reset();
  }

  @Test
  void bodyOverTenMegabytesIsRefusedBy413ProblemDetailBeforeItIsStored() throws Exception {
    byte[] oversized = new byte[TEN_MB + 1];
    System.arraycopy("%PDF-1.7\n".getBytes(StandardCharsets.US_ASCII), 0, oversized, 0, 9);

    HttpResponse<String> response = upload(oversized);

    assertThat(response.statusCode()).isEqualTo(413);
    assertThat(response.headers().firstValue("Content-Type"))
        .hasValueSatisfying(type -> assertThat(type).startsWith("application/problem+json"));
    assertThat(code(response)).isEqualTo("file_too_large");
    assertNothingKept();
  }

  static Stream<Arguments> hostileFiles() {
    return Stream.of(
        Arguments.argumentSet(
            "html with a pdf content type",
            SyntheticPdfs.htmlPretendingToBePdf(),
            415,
            "not_a_pdf"),
        Arguments.argumentSet(
            "magic bytes then garbage", SyntheticPdfs.magicBytesThenGarbage(), 415, "not_a_pdf"),
        Arguments.argumentSet("51 pages", SyntheticPdfs.withPages(51), 422, "too_many_pages"),
        Arguments.argumentSet(
            "user password", SyntheticPdfs.encryptedWithUserPassword(), 422, "encrypted_pdf"),
        Arguments.argumentSet(
            "owner password only",
            SyntheticPdfs.encryptedWithOwnerPasswordOnly(),
            422,
            "encrypted_pdf"));
  }

  @ParameterizedTest
  @MethodSource("hostileFiles")
  void hostileFileIsRefusedWithItsCodeAndLeavesNothing(byte[] bytes, int status, String code)
      throws Exception {
    HttpResponse<String> response = upload(bytes);

    assertThat(response.statusCode()).isEqualTo(status);
    assertThat(code(response)).isEqualTo(code);
    assertNothingKept();
  }

  @Test
  void validPdfIsAcceptedSoTheLimitsAreNotRefusingEverything() throws Exception {
    HttpResponse<String> response = upload(SyntheticPdfs.withPages(50));

    assertThat(response.statusCode()).isEqualTo(202);
    assertThat(data.documentCount()).isEqualTo(1);
  }

  /**
   * The design limit is 30 seconds; this context uses a short one so the test stays fast. Its own
   * context means its own server, so it injects its own port and data.
   */
  @Nested
  @TestPropertySource(properties = "cairn.documents.parse-timeout=50ms")
  class SlowParse {

    @LocalServerPort private int slowPort;
    @Autowired private UploadTestData slowData;

    @Test
    void pdfThatTakesLongerThanTheLimitToOpenIsRefusedAsParseTimeout() throws Exception {
      slowData.reset();

      HttpResponse<String> response = upload(slowPort, SyntheticPdfs.slowToOpen());

      assertThat(response.statusCode()).isEqualTo(422);
      assertThat(code(response)).isEqualTo("parse_timeout");
      assertThat(slowData.documentCount()).isZero();
      // The interrupted parser may still be closing its scratch files.
      await().atMost(Duration.ofSeconds(30)).until(() -> slowData.files().isEmpty());
    }
  }

  private void assertNothingKept() {
    assertThat(data.documentCount()).isZero();
    assertThat(data.jobCount()).isZero();
    assertThat(data.files()).isEmpty();
  }

  private HttpResponse<String> upload(byte[] pdf) throws IOException, InterruptedException {
    return upload(port, pdf);
  }

  private HttpResponse<String> upload(int serverPort, byte[] pdf)
      throws IOException, InterruptedException {
    HttpResponse<String> probe =
        http.send(
            HttpRequest.newBuilder(uri(serverPort, "/test/csrf")).GET().build(),
            HttpResponse.BodyHandlers.ofString());
    String cookie = probe.headers().firstValue("Set-Cookie").orElseThrow().split(";", 2)[0];
    String token = JsonPath.read(probe.body(), "$.token");
    String boundary = "boundary" + UUID.randomUUID().toString().replace("-", "");
    HttpRequest request =
        HttpRequest.newBuilder(uri(serverPort, "/api/v1/documents"))
            .timeout(Duration.ofSeconds(60))
            .header("Content-Type", "multipart/form-data; boundary=" + boundary)
            .header("Cookie", cookie)
            .header("X-CSRF-TOKEN", token)
            .POST(HttpRequest.BodyPublishers.ofByteArray(multipart(boundary, pdf)))
            .build();
    return http.send(request, HttpResponse.BodyHandlers.ofString());
  }

  private static byte[] multipart(String boundary, byte[] pdf) throws IOException {
    ByteArrayOutputStream body = new ByteArrayOutputStream(pdf.length + 512);
    body.write(
        ("--" + boundary + "\r\nContent-Disposition: form-data; name=\"kind\"\r\n\r\nsbc\r\n")
            .getBytes(StandardCharsets.US_ASCII));
    body.write(
        ("--"
                + boundary
                + "\r\nContent-Disposition: form-data; name=\"file\"; filename=\"synthetic.pdf\""
                + "\r\nContent-Type: application/pdf\r\n\r\n")
            .getBytes(StandardCharsets.US_ASCII));
    body.write(pdf);
    body.write(("\r\n--" + boundary + "--\r\n").getBytes(StandardCharsets.US_ASCII));
    return body.toByteArray();
  }

  private static URI uri(int serverPort, String path) {
    return URI.create("http://127.0.0.1:" + serverPort + path);
  }

  private static String code(HttpResponse<String> response) {
    return JsonPath.read(response.body(), "$.code");
  }

  /** Hands out a CSRF token and session cookie, which T-014 will expose for real clients. */
  @RestController
  static class CsrfProbe {

    @GetMapping("/test/csrf")
    Map<String, String> token(CsrfToken token) {
      return Map.of("token", token.getToken());
    }
  }
}
