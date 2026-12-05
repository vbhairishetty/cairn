package app.cairn;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.CookieManager;
import java.net.ServerSocket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Criterion 4 in the shipped form: starts the repackaged jar as a user would, with a relative
 * {@code -jar} path from the jar's own folder, so {@code java.class.path} is the relative jar name.
 * An upload of a synthetic text PDF runs the upload inspector and then an extraction job, whose
 * child starts through Spring Boot's {@code PropertiesLauncher} from the extract work folder. The
 * job ends {@code done} only if that child ran and its output passed the parser.
 */
class PackagedJarExtractionIT {

  private static final JsonMapper JSON = JsonMapper.builder().build();
  private static final Path TARGET = Path.of("target");

  @TempDir Path dir;

  @Test
  void anUploadToThePackagedJarIsExtractedByAChildStartedThroughPropertiesLauncher()
      throws Exception {
    Path jar = repackagedJar();
    Path dataDir = Files.createDirectory(dir.resolve("data"));
    int port = freePort();
    try (PostgreSQLContainer postgres =
        new PostgreSQLContainer(
            DockerImageName.parse(
                    TestcontainersConfiguration.composeImage(Path.of("docker-compose.yml")))
                .asCompatibleSubstituteFor("postgres"))) {
      postgres.start();
      ProcessBuilder builder =
          new ProcessBuilder(
                  Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                  "-jar",
                  jar.getFileName().toString())
              .directory(jar.getParent().toFile())
              .redirectErrorStream(true)
              .redirectOutput(dir.resolve("app.log").toFile());
      builder.environment().put("CAIRN_DB_URL", postgres.getJdbcUrl());
      builder.environment().put("CAIRN_DB_USER", postgres.getUsername());
      builder.environment().put("CAIRN_DB_PASSWORD", postgres.getPassword());
      builder.environment().put("CAIRN_DATA_DIR", dataDir.toString());
      builder.environment().put("SERVER_PORT", Integer.toString(port));
      Process app = builder.start();
      try {
        app.getOutputStream().close();
        HttpClient http =
            HttpClient.newBuilder()
                .cookieHandler(new CookieManager())
                .connectTimeout(Duration.ofSeconds(5))
                .build();
        URI base = URI.create("http://127.0.0.1:" + port);
        JsonNode csrf = awaitCsrf(http, base, app);

        UUID jobId = upload(http, base, csrf);
        String status = awaitJobEnd(http, base, jobId);

        assertThat(status).isEqualTo("done");
      } finally {
        app.destroy();
        if (!app.waitFor(30, TimeUnit.SECONDS)) {
          app.destroyForcibly().waitFor();
        }
      }
    }
  }

  private static Path repackagedJar() throws IOException {
    try (Stream<Path> files = Files.list(TARGET)) {
      List<Path> jars =
          files.filter(f -> f.getFileName().toString().matches("cairn-.*\\.jar")).toList();
      assertThat(jars).as("the repackaged jar from the package phase").hasSize(1);
      return jars.getFirst().toAbsolutePath();
    }
  }

  private static int freePort() throws IOException {
    try (ServerSocket socket = new ServerSocket(0)) {
      return socket.getLocalPort();
    }
  }

  private static JsonNode awaitCsrf(HttpClient http, URI base, Process app) {
    HttpRequest request = HttpRequest.newBuilder(base.resolve("/api/v1/csrf")).GET().build();
    return await()
        .atMost(Duration.ofSeconds(120))
        .pollInterval(Duration.ofMillis(500))
        .ignoreExceptions()
        .until(
            () -> {
              assertThat(app.isAlive()).as("the packaged app is running").isTrue();
              HttpResponse<String> response =
                  http.send(request, HttpResponse.BodyHandlers.ofString());
              return response.statusCode() == 200 ? JSON.readTree(response.body()) : null;
            },
            node -> node != null);
  }

  private static UUID upload(HttpClient http, URI base, JsonNode csrf) throws Exception {
    String boundary = "synthetic-" + UUID.randomUUID();
    ByteArrayOutputStream body = new ByteArrayOutputStream();
    body.writeBytes(
        ("--"
                + boundary
                + "\r\nContent-Disposition: form-data; name=\"kind\"\r\n\r\nsbc\r\n--"
                + boundary
                + "\r\nContent-Disposition: form-data; name=\"file\"; filename=\"synthetic.pdf\""
                + "\r\nContent-Type: application/pdf\r\n\r\n")
            .getBytes(StandardCharsets.US_ASCII));
    body.writeBytes(textPdf());
    body.writeBytes(("\r\n--" + boundary + "--\r\n").getBytes(StandardCharsets.US_ASCII));
    HttpRequest request =
        HttpRequest.newBuilder(base.resolve("/api/v1/documents"))
            .header("Content-Type", "multipart/form-data; boundary=" + boundary)
            .header(csrf.get("headerName").stringValue(), csrf.get("token").stringValue())
            .POST(HttpRequest.BodyPublishers.ofByteArray(body.toByteArray()))
            .build();
    HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());
    assertThat(response.statusCode()).isEqualTo(202);
    return UUID.fromString(JSON.readTree(response.body()).get("jobId").stringValue());
  }

  private static String awaitJobEnd(HttpClient http, URI base, UUID jobId) {
    HttpRequest request =
        HttpRequest.newBuilder(base.resolve("/api/v1/jobs/" + jobId)).GET().build();
    return await()
        .atMost(Duration.ofSeconds(90))
        .pollInterval(Duration.ofMillis(500))
        .until(
            () ->
                JSON.readTree(http.send(request, HttpResponse.BodyHandlers.ofString()).body())
                    .get("status")
                    .stringValue(),
            status -> status.equals("done") || status.equals("failed"));
  }

  /**
   * Two pages, each with a line of more than 50 characters, so no page needs OCR, starting with two
   * of the three required SBC headings, so the child does not refuse it as {@code not_an_sbc}.
   */
  private static byte[] textPdf() throws IOException {
    try (PDDocument document = new PDDocument()) {
      List<String> headings = List.of("Important Questions", "About these Coverage Examples:");
      for (int page = 1; page <= 2; page++) {
        PDPage pdfPage = new PDPage();
        document.addPage(pdfPage);
        try (PDPageContentStream content = new PDPageContentStream(document, pdfPage)) {
          content.beginText();
          content.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA), 10);
          content.newLineAtOffset(72, 700);
          content.showText(
              headings.get(page - 1)
                  + " synthetic packaged jar check page "
                  + page
                  + " "
                  + UUID.randomUUID());
          content.endText();
        }
      }
      ByteArrayOutputStream out = new ByteArrayOutputStream();
      document.save(out);
      return out.toByteArray();
    }
  }
}
