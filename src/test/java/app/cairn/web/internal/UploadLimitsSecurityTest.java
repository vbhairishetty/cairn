package app.cairn.web.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import app.cairn.CairnApplication;
import app.cairn.TestcontainersConfiguration;
import app.cairn.documents.SyntheticPdfs;
import app.cairn.documents.UploadTestData;
import app.cairn.documents.UploadTestDataConfiguration;
import com.jayway.jsonpath.JsonPath;
import jakarta.servlet.MultipartConfigElement;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Duration;
import java.util.Arrays;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.locks.LockSupport;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * TM-01: hostile uploads are refused by the running server (real Tomcat, real multipart limits) and
 * leave no row, no stored file and no temporary file. Errors raised before the controller (security
 * filters, the container) are problem details too.
 */
@SpringBootTest(
    classes = CairnApplication.class,
    webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = "cairn.jobs.worker-enabled=false")
@Import({
  TestcontainersConfiguration.class,
  UploadTestDataConfiguration.class,
  UploadLimitsSecurityTest.CsrfProbe.class
})
@ExtendWith(OutputCaptureExtension.class)
class UploadLimitsSecurityTest {

  private static final int TEN_MB = 10 * 1024 * 1024;
  private static final HttpClient HTTP =
      HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();

  // The real server is built before beans, so the folder is set before the context starts. The
  // nested context inherits it; each test empties it first.
  private static final Path DATA_DIR = UploadTestDataConfiguration.newDataDirectory();

  @DynamicPropertySource
  static void dataDirectory(DynamicPropertyRegistry registry) {
    registry.add("cairn.documents.data-dir", DATA_DIR::toString);
  }

  @LocalServerPort private int port;
  @Autowired private UploadTestData data;
  @Autowired private MultipartConfigElement multipart;

  @BeforeEach
  void startEmpty() {
    data.reset();
  }

  @Test
  void bodyOverTenMegabytesIsRefusedBy413ProblemDetailBeforeItIsStored() throws Exception {
    HttpResponse<String> response = send(port, Csrf.HEADER, multipart(oversized()));

    assertProblem(response, 413, "file_too_large");
    assertNothingKept(data);
  }

  @Test
  void bodyOverTenMegabytesWithoutAnyTokenIs413ProblemDetail() throws Exception {
    HttpResponse<String> response = send(port, Csrf.NONE, multipart(oversized()));

    assertProblem(response, 413, "file_too_large");
    assertNothingKept(data);
  }

  @Test
  void bodyOverTenMegabytesWithTheTokenAsAFormFieldIs413ProblemDetail() throws Exception {
    HttpResponse<String> response = send(port, Csrf.FORM_FIELD, multipart(oversized()));

    assertProblem(response, 413, "file_too_large");
    assertNothingKept(data);
  }

  @Test
  void uploadWithoutACsrfTokenIs403ProblemDetail() throws Exception {
    HttpResponse<String> response = send(port, Csrf.NONE, multipart(SyntheticPdfs.withPages(1)));

    assertProblem(response, 403, "csrf_failed");
    assertNothingKept(data);
  }

  @Test
  void truncatedMultipartBodyIs400WithoutAnErrorLog(CapturedOutput output) throws Exception {
    byte[] whole = multipart(SyntheticPdfs.withPages(1));
    byte[] truncated = Arrays.copyOf(whole, whole.length / 2);

    HttpResponse<String> response = send(port, Csrf.HEADER, truncated);

    assertProblem(response, 400, "invalid_request");
    assertNothingKept(data);
    assertThat(output.getAll()).doesNotContain(" ERROR ");
  }

  @Test
  void multipartPartsAreBufferedInAnOwnerOnlyFolderInsideTheDataDirectory() throws IOException {
    Path location = Path.of(multipart.getLocation());

    assertThat(location).isEqualTo(data.dataDir().toAbsolutePath().resolve("multipart"));
    assertThat(Files.getPosixFilePermissions(location))
        .isEqualTo(PosixFilePermissions.fromString("rwx------"));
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
    HttpResponse<String> response = send(port, Csrf.HEADER, multipart(bytes));

    assertProblem(response, status, code);
    assertNothingKept(data);
  }

  @Test
  void validPdfIsAcceptedSoTheLimitsAreNotRefusingEverything() throws Exception {
    HttpResponse<String> response = send(port, Csrf.HEADER, multipart(SyntheticPdfs.withPages(50)));

    assertThat(response.statusCode()).isEqualTo(202);
    assertThat(data.documentCount()).isEqualTo(1);
  }

  /**
   * The design limit is 30 seconds; this context uses a short one so the tests stay fast, and the
   * default cap of 2 live parses. Its own context means its own server, port and data.
   */
  @Nested
  @TestPropertySource(properties = "cairn.documents.parse-timeout=50ms")
  class SlowParse {

    @LocalServerPort private int slowPort;
    @Autowired private UploadTestData slowData;

    @BeforeEach
    void startIdle() {
      await().atMost(Duration.ofSeconds(60)).until(() -> parserThreads() == 0);
      slowData.reset();
    }

    @Test
    void pdfThatTakesLongerThanTheLimitToOpenIsRefusedAsParseTimeout() throws Exception {
      HttpResponse<String> response =
          send(slowPort, Csrf.HEADER, multipart(SyntheticPdfs.slowToOpen()));

      assertProblem(response, 422, "parse_timeout");
      assertThat(slowData.documentCount()).isZero();
      // The interrupted parser may still be closing its scratch files.
      await().atMost(Duration.ofSeconds(30)).until(() -> slowData.files().isEmpty());
    }
  }

  /**
   * The security review's 9.7 MB object-stream bomb (about 9.5 GB of deflated zeros) under the
   * design's 30-second limit: two at once are refused by the decoded-size budget before PDFBox
   * opens them, the server keeps answering, and the heap does not grow by gigabytes.
   */
  @Test
  void largeObjectStreamBombsAreRefusedQuicklyWithoutStallingTheServer() throws Exception {
    byte[] body = multipart(SyntheticPdfs.largeObjectStreamBomb());
    HeapSampler heap = HeapSampler.start();
    long start = System.nanoTime();

    CompletableFuture<HttpResponse<String>> first = sendAsync(body);
    CompletableFuture<HttpResponse<String>> second = sendAsync(body);
    long unrelatedStart = System.nanoTime();
    HttpResponse<String> unrelated =
        HTTP.send(
            HttpRequest.newBuilder(uri(port, "/api/v1/jobs/" + UUID.randomUUID())).GET().build(),
            HttpResponse.BodyHandlers.ofString());
    Duration unrelatedTook = Duration.ofNanos(System.nanoTime() - unrelatedStart);
    HttpResponse<String> firstResponse = first.get(60, TimeUnit.SECONDS);
    HttpResponse<String> secondResponse = second.get(60, TimeUnit.SECONDS);
    Duration bothTook = Duration.ofNanos(System.nanoTime() - start);
    long heapGrowth = heap.stop();

    assertProblem(firstResponse, 422, "decompression_limit");
    assertProblem(secondResponse, 422, "decompression_limit");
    assertThat(bothTook).isLessThan(Duration.ofSeconds(15));
    assertThat(unrelated.statusCode()).isEqualTo(404);
    assertThat(unrelatedTook).isLessThan(Duration.ofSeconds(1));
    assertThat(heapGrowth).isLessThan(512L * 1024 * 1024);
    assertNothingKept(data);
  }

  /**
   * Every spelling the security review used to slip the bomb past a stream scanner is refused,
   * whichever layer catches it (the decode budget or the child JVM's heap limit), without the app
   * JVM running out of memory or stalling.
   */
  @ParameterizedTest
  @EnumSource(SyntheticPdfs.BombSpelling.class)
  void everySpellingOfTheLargeBombIsRefusedWithoutHurtingTheServer(
      SyntheticPdfs.BombSpelling spelling) throws Exception {
    byte[] body = multipart(SyntheticPdfs.largeObjectStreamBomb(spelling));
    HeapSampler heap = HeapSampler.start();

    CompletableFuture<HttpResponse<String>> upload = sendAsync(body);
    long unrelatedStart = System.nanoTime();
    HttpResponse<String> unrelated =
        HTTP.send(
            HttpRequest.newBuilder(uri(port, "/api/v1/jobs/" + UUID.randomUUID())).GET().build(),
            HttpResponse.BodyHandlers.ofString());
    Duration unrelatedTook = Duration.ofNanos(System.nanoTime() - unrelatedStart);
    HttpResponse<String> response = upload.get(60, TimeUnit.SECONDS);
    long heapGrowth = heap.stop();

    assertProblem(response, 422, "decompression_limit");
    assertThat(unrelated.statusCode()).isEqualTo(404);
    assertThat(unrelatedTook).isLessThan(Duration.ofSeconds(1));
    assertThat(heapGrowth).isLessThan(512L * 1024 * 1024);
    assertNothingKept(data);
  }

  private CompletableFuture<HttpResponse<String>> sendAsync(byte[] body) {
    return CompletableFuture.supplyAsync(() -> {
      try {
        return send(port, Csrf.HEADER, body);
      } catch (IOException e) {
        throw new UncheckedIOException(e);
      } catch (InterruptedException e) {
        Thread.currentThread().interrupt();
        throw new IllegalStateException(e);
      }
    });
  }

  /** Samples used heap every 10 ms and reports the peak above the starting level. */
  private static final class HeapSampler {
    private final long baseline;
    private final AtomicLong peak = new AtomicLong();
    private final Thread thread;
    private volatile boolean running = true;

    private HeapSampler() {
      baseline = used();
      thread =
          new Thread(
              () -> {
                while (running) {
                  peak.accumulateAndGet(used(), Math::max);
                  LockSupport.parkNanos(10_000_000L);
                }
              },
              "heap-sampler");
      thread.setDaemon(true);
    }

    static HeapSampler start() {
      HeapSampler sampler = new HeapSampler();
      sampler.thread.start();
      return sampler;
    }

    long stop() throws InterruptedException {
      running = false;
      thread.join();
      return Math.max(0, peak.get() - baseline);
    }

    private static long used() {
      Runtime runtime = Runtime.getRuntime();
      return runtime.totalMemory() - runtime.freeMemory();
    }
  }

  private static long parserThreads() {
    return Thread.getAllStackTraces().keySet().stream()
        .filter(t -> t.getName().startsWith("pdf-inspect-"))
        .count();
  }

  private static void assertProblem(HttpResponse<String> response, int status, String code) {
    assertThat(response.statusCode()).isEqualTo(status);
    assertThat(response.headers().firstValue("Content-Type"))
        .hasValueSatisfying(type -> assertThat(type).startsWith("application/problem+json"));
    assertThat(code(response)).isEqualTo(code);
  }

  private static String code(HttpResponse<String> response) {
    return JsonPath.read(response.body(), "$.code");
  }

  private static void assertNothingKept(UploadTestData data) {
    assertThat(data.documentCount()).isZero();
    assertThat(data.jobCount()).isZero();
    assertThat(data.files()).isEmpty();
    // Spring deletes the container's part files just after the response is sent.
    await().atMost(Duration.ofSeconds(10)).until(() -> data.multipartFiles().isEmpty());
  }

  private static byte[] oversized() {
    byte[] bytes = new byte[TEN_MB + 1];
    System.arraycopy("%PDF-1.7\n".getBytes(StandardCharsets.US_ASCII), 0, bytes, 0, 9);
    return bytes;
  }

  /** How a request carries its CSRF token. */
  private enum Csrf {
    NONE,
    HEADER,
    FORM_FIELD
  }

  private static final String BOUNDARY = "boundary" + UUID.randomUUID().toString().replace("-", "");

  private static HttpResponse<String> send(int serverPort, Csrf csrf, byte[] body)
      throws IOException, InterruptedException {
    HttpRequest.Builder request =
        HttpRequest.newBuilder(uri(serverPort, "/api/v1/documents"))
            .timeout(Duration.ofSeconds(60))
            .header("Content-Type", "multipart/form-data; boundary=" + BOUNDARY);
    byte[] payload = body;
    if (csrf != Csrf.NONE) {
      HttpResponse<String> probe =
          HTTP.send(
              HttpRequest.newBuilder(uri(serverPort, "/test/csrf")).GET().build(),
              HttpResponse.BodyHandlers.ofString());
      String token = JsonPath.read(probe.body(), "$.token");
      request.header(
          "Cookie", probe.headers().firstValue("Set-Cookie").orElseThrow().split(";", 2)[0]);
      if (csrf == Csrf.HEADER) {
        request.header("X-CSRF-TOKEN", token);
      } else {
        payload = withTokenField(token, body);
      }
    }
    return HTTP.send(
        request.POST(HttpRequest.BodyPublishers.ofByteArray(payload)).build(),
        HttpResponse.BodyHandlers.ofString());
  }

  private static byte[] multipart(byte[] pdf) throws IOException {
    ByteArrayOutputStream body = new ByteArrayOutputStream(pdf.length + 512);
    body.write(field("kind", "sbc"));
    body.write(
        ("--"
                + BOUNDARY
                + "\r\nContent-Disposition: form-data; name=\"file\"; filename=\"synthetic.pdf\""
                + "\r\nContent-Type: application/pdf\r\n\r\n")
            .getBytes(StandardCharsets.US_ASCII));
    body.write(pdf);
    body.write(("\r\n--" + BOUNDARY + "--\r\n").getBytes(StandardCharsets.US_ASCII));
    return body.toByteArray();
  }

  private static byte[] withTokenField(String token, byte[] body) throws IOException {
    ByteArrayOutputStream out = new ByteArrayOutputStream(body.length + 256);
    out.write(field("_csrf", token));
    out.write(body);
    return out.toByteArray();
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

  private static URI uri(int serverPort, String path) {
    return URI.create("http://127.0.0.1:" + serverPort + path);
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
