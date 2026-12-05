package app.cairn.web.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import app.cairn.CairnApplication;
import app.cairn.TestcontainersConfiguration;
import app.cairn.documents.DocumentKind;
import app.cairn.documents.DocumentStore;
import app.cairn.documents.DocumentsTestConfiguration;
import app.cairn.documents.StoreResult;
import app.cairn.documents.SyntheticPdfs;
import app.cairn.documents.UploadTestData;
import app.cairn.jobs.JobQueue;
import app.cairn.jobs.JobStatus;
import app.cairn.jobs.JobType;
import app.cairn.jobs.JobView;
import com.jayway.jsonpath.JsonPath;
import java.io.ByteArrayInputStream;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockMultipartHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

@SpringBootTest(classes = CairnApplication.class, properties = "cairn.jobs.worker-enabled=false")
@Import({TestcontainersConfiguration.class, DocumentsTestConfiguration.class})
@ExtendWith(OutputCaptureExtension.class)
class UploadApiTest {

  private static final String CLIENT_FILE_NAME = "Synthetic-Person-Benefits-2026.pdf";
  private static final int TEN_MB = 10 * 1024 * 1024;

  @Autowired private WebApplicationContext context;
  @Autowired private UploadTestData data;
  @Autowired private JobQueue jobs;
  @Autowired private DocumentStore documents;

  private MockMvc mvc;

  @BeforeEach
  void setUp() {
    data.reset();
    // A browser always sends Host; MockMvc does not, and the Host check refuses a request without
    // it.
    mvc =
        MockMvcBuilders.webAppContextSetup(context)
            .defaultRequest(get("/").header(HttpHeaders.HOST, "localhost"))
            .apply(springSecurity())
            .build();
  }

  @Test
  void newPdfReturns202WithIdsAndQueuesOneExtractJob() throws Exception {
    MvcResult result =
        mvc.perform(upload(SyntheticPdfs.withPages(2), "sbc"))
            .andExpect(status().isAccepted())
            .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
            .andReturn();

    UUID documentId = id(result, "$.documentId");
    UUID jobId = id(result, "$.jobId");
    assertThat(jobs.status(jobId))
        .contains(new JobView(jobId, JobType.EXTRACT, documentId, JobStatus.QUEUED, 0, null));
    assertThat(documents.find(documentId))
        .get()
        .satisfies(d -> {
          assertThat(d.kind()).isEqualTo(DocumentKind.SBC);
          assertThat(d.pageCount()).isEqualTo(2);
        });
    assertThat(data.jobCount()).isEqualTo(1);
    assertThat(data.files()).hasSize(1);
  }

  @Test
  void sameFileAgainReturns200WithTheSameIds() throws Exception {
    byte[] pdf = SyntheticPdfs.withPages(1);
    MvcResult first = mvc.perform(upload(pdf, "sbc")).andExpect(status().isAccepted()).andReturn();

    mvc.perform(upload(pdf, "sbc"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.documentId").value(id(first, "$.documentId").toString()))
        .andExpect(jsonPath("$.jobId").value(id(first, "$.jobId").toString()));
    assertThat(data.documentCount()).isEqualTo(1);
    assertThat(data.jobCount()).isEqualTo(1);
  }

  @Test
  void sameFileAfterItsJobFailedRequeuesTheJob() throws Exception {
    byte[] pdf = SyntheticPdfs.withPages(1);
    UUID jobId = id(mvc.perform(upload(pdf, "sbc")).andReturn(), "$.jobId");
    data.markJobFailed(jobId);

    mvc.perform(upload(pdf, "sbc"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.jobId").value(jobId.toString()));

    assertThat(jobs.status(jobId))
        .get()
        .satisfies(job -> {
          assertThat(job.status()).isEqualTo(JobStatus.QUEUED);
          assertThat(job.attempts()).isZero();
        });
  }

  @Test
  void sameFileAfterItsJobFinishedReusesTheResult() throws Exception {
    byte[] pdf = SyntheticPdfs.withPages(1);
    UUID jobId = id(mvc.perform(upload(pdf, "sbc")).andReturn(), "$.jobId");
    data.markJobDone(jobId);

    mvc.perform(upload(pdf, "sbc")).andExpect(status().isOk());

    assertThat(jobs.status(jobId)).get().extracting(JobView::status).isEqualTo(JobStatus.DONE);
  }

  @Test
  void storedDocumentWithoutAJobGetsOneOnTheNextUpload() throws Exception {
    byte[] pdf = SyntheticPdfs.withPages(1);
    StoreResult stored = documents.store(DocumentKind.SBC, new ByteArrayInputStream(pdf));
    UUID documentId = ((StoreResult.Stored) stored).document().id();

    MvcResult result =
        mvc.perform(upload(pdf, "sbc"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.documentId").value(documentId.toString()))
            .andReturn();

    assertThat(jobs.status(id(result, "$.jobId")))
        .get()
        .extracting(JobView::documentId, JobView::status)
        .containsExactly(documentId, JobStatus.QUEUED);
  }

  @ParameterizedTest
  @ValueSource(strings = {"dental", "vision", "brochure"})
  void nonSbcUploadIsStoredWithItsKindAndGetsNoJob(String kind) throws Exception {
    MvcResult result =
        mvc.perform(upload(SyntheticPdfs.withPages(1), kind))
            .andExpect(status().isAccepted())
            .andExpect(jsonPath("$.jobId").value(nullValue()))
            .andReturn();

    UUID documentId = id(result, "$.documentId");
    assertThat(documents.find(documentId)).get().extracting(d -> d.kind().code()).isEqualTo(kind);
    assertThat(data.jobCount()).isZero();
    assertThat(data.files()).hasSize(1);
  }

  @Test
  void sameNonSbcFileAgainReturns200WithNullJobAndNoJob() throws Exception {
    byte[] pdf = SyntheticPdfs.withPages(1);
    MvcResult first =
        mvc.perform(upload(pdf, "dental")).andExpect(status().isAccepted()).andReturn();

    mvc.perform(upload(pdf, "dental"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.documentId").value(id(first, "$.documentId").toString()))
        .andExpect(jsonPath("$.jobId").value(nullValue()));
    assertThat(data.documentCount()).isEqualTo(1);
    assertThat(data.jobCount()).isZero();
  }

  @Test
  void sameFileFirstAsDentalThenAsSbcReturns409AndNoJob() throws Exception {
    byte[] pdf = SyntheticPdfs.withPages(1);
    UUID documentId = id(mvc.perform(upload(pdf, "dental")).andReturn(), "$.documentId");

    mvc.perform(upload(pdf, "sbc"))
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.code").value("kind_conflict"))
        .andExpect(jsonPath("$.documentId").value(documentId.toString()));
    assertThat(data.jobCount()).isZero();
  }

  @Test
  void sameFileWithAnotherKindReturns409() throws Exception {
    byte[] pdf = SyntheticPdfs.withPages(1);
    UUID documentId = id(mvc.perform(upload(pdf, "sbc")).andReturn(), "$.documentId");

    mvc.perform(upload(pdf, "dental"))
        .andExpect(status().isConflict())
        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
        .andExpect(jsonPath("$.code").value("kind_conflict"))
        .andExpect(jsonPath("$.documentId").value(documentId.toString()));
    assertThat(data.documentCount()).isEqualTo(1);
  }

  @Test
  void twoConcurrentUploadsOfANewFileReturnOne202AndOne200() throws Exception {
    byte[] pdf = SyntheticPdfs.withPages(3);
    CyclicBarrier start = new CyclicBarrier(2);
    Callable<MvcResult> call =
        () -> {
          start.await(30, TimeUnit.SECONDS);
          return mvc.perform(upload(pdf, "sbc")).andReturn();
        };
    List<MvcResult> results;
    try (ExecutorService pool = Executors.newFixedThreadPool(2)) {
      List<Future<MvcResult>> futures = pool.invokeAll(List.of(call, call));
      results =
          List.of(
              futures.get(0).get(60, TimeUnit.SECONDS), futures.get(1).get(60, TimeUnit.SECONDS));
    }

    assertThat(results)
        .extracting(r -> r.getResponse().getStatus())
        .containsExactlyInAnyOrder(202, 200);
    assertThat(results)
        .extracting(r -> id(r, "$.jobId"))
        .containsOnly(id(results.get(0), "$.jobId"));
    assertThat(data.documentCount()).isEqualTo(1);
    assertThat(data.jobCount()).isEqualTo(1);
    assertThat(data.files()).hasSize(1);
  }

  static Stream<Arguments> refusedUploads() {
    return Stream.of(
        Arguments.argumentSet(
            "html labelled as pdf",
            SyntheticPdfs.htmlPretendingToBePdf(),
            MediaType.APPLICATION_PDF_VALUE,
            415,
            "not_a_pdf"),
        Arguments.argumentSet(
            "pdf labelled as text",
            SyntheticPdfs.withPages(1),
            MediaType.TEXT_PLAIN_VALUE,
            415,
            "not_a_pdf"),
        Arguments.argumentSet(
            "pdf without a content type", SyntheticPdfs.withPages(1), null, 415, "not_a_pdf"),
        Arguments.argumentSet(
            "malformed content type", SyntheticPdfs.withPages(1), "application/", 415, "not_a_pdf"),
        Arguments.argumentSet(
            "51 pages",
            SyntheticPdfs.withPages(51),
            MediaType.APPLICATION_PDF_VALUE,
            422,
            "too_many_pages"),
        Arguments.argumentSet(
            "encrypted",
            SyntheticPdfs.encryptedWithUserPassword(),
            MediaType.APPLICATION_PDF_VALUE,
            422,
            "encrypted_pdf"),
        Arguments.argumentSet(
            "over 10 MB", oversizedPdf(), MediaType.APPLICATION_PDF_VALUE, 413, "file_too_large"));
  }

  @ParameterizedTest
  @MethodSource("refusedUploads")
  void refusedUploadIsAProblemDetailAndLeavesNothingBehind(
      byte[] bytes, String contentType, int status, String code) throws Exception {
    mvc.perform(upload(bytes, "sbc", contentType))
        .andExpect(status().is(status))
        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
        .andExpect(jsonPath("$.status").value(status))
        .andExpect(jsonPath("$.code").value(code));

    assertThat(data.documentCount()).isZero();
    assertThat(data.jobCount()).isZero();
    assertThat(data.files()).isEmpty();
  }

  static Stream<Arguments> badRequests() {
    MockMultipartFile pdf =
        new MockMultipartFile(
            "file", CLIENT_FILE_NAME, MediaType.APPLICATION_PDF_VALUE, SyntheticPdfs.withPages(1));
    return Stream.of(
        Arguments.argumentSet(
            "unknown kind", multipart("/api/v1/documents").file(pdf).param("kind", "invoice")),
        Arguments.argumentSet("missing kind", multipart("/api/v1/documents").file(pdf)),
        Arguments.argumentSet("missing file", multipart("/api/v1/documents").param("kind", "sbc")));
  }

  @ParameterizedTest
  @MethodSource("badRequests")
  void malformedRequestReturns400ProblemDetail(MockMultipartHttpServletRequestBuilder request)
      throws Exception {
    mvc.perform(request.with(csrf().asHeader()))
        .andExpect(status().isBadRequest())
        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
        .andExpect(jsonPath("$.code").value("invalid_request"));
  }

  @Test
  void problemDetailCarriesNoStackTracePathFileNameOrDocumentText() throws Exception {
    byte[] html = SyntheticPdfs.htmlPretendingToBePdf();

    String body =
        mvc.perform(upload(html, "sbc"))
            .andExpect(status().isUnsupportedMediaType())
            .andReturn()
            .getResponse()
            .getContentAsString();

    assertThat(body)
        .doesNotContain(CLIENT_FILE_NAME)
        .doesNotContain(data.dataDir().toString())
        .doesNotContain("synthetic, not a pdf")
        .doesNotContain("Exception")
        .doesNotContain("at app.cairn")
        .doesNotContain("\"trace\"");
  }

  @Test
  void clientFileNameIsNeverStoredLoggedOrReturned(CapturedOutput output) throws Exception {
    String body =
        mvc.perform(upload(SyntheticPdfs.withPages(1), "sbc"))
            .andExpect(status().isAccepted())
            .andReturn()
            .getResponse()
            .getContentAsString();

    assertThat(body).doesNotContain(CLIENT_FILE_NAME);
    assertThat(data.documentRowsAsText())
        .doesNotContain(CLIENT_FILE_NAME)
        .doesNotContain("Synthetic-Person");
    assertThat(data.files()).extracting(Object::toString).noneMatch(n -> n.contains("Synthetic"));
    assertThat(output.getAll()).doesNotContain(CLIENT_FILE_NAME);
  }

  @Test
  void uploadWithoutACsrfTokenIsForbidden() throws Exception {
    mvc.perform(
            multipart("/api/v1/documents")
                .file(
                    new MockMultipartFile(
                        "file",
                        CLIENT_FILE_NAME,
                        MediaType.APPLICATION_PDF_VALUE,
                        SyntheticPdfs.withPages(1)))
                .param("kind", "sbc"))
        .andExpect(status().isForbidden());

    assertThat(data.documentCount()).isZero();
  }

  @Test
  void thereIsNoLoginPageOrBasicAuthChallenge() throws Exception {
    mvc.perform(get("/login")).andExpect(status().isNotFound());
    mvc.perform(
            get("/api/v1/jobs/{id}", UUID.randomUUID())
                .header(HttpHeaders.AUTHORIZATION, "Basic eDp5"))
        .andExpect(status().isNotFound())
        .andExpect(header().doesNotExist(HttpHeaders.WWW_AUTHENTICATE));
  }

  @Test
  void noUserStoreIsConfiguredSoNoPasswordIsGenerated() {
    assertThat(context.getBeanNamesForType(UserDetailsService.class)).isEmpty();
  }

  private static MockMultipartHttpServletRequestBuilder upload(byte[] bytes, String kind) {
    return upload(bytes, kind, MediaType.APPLICATION_PDF_VALUE);
  }

  private static MockMultipartHttpServletRequestBuilder upload(
      byte[] bytes, String kind, String contentType) {
    MockMultipartHttpServletRequestBuilder request =
        multipart("/api/v1/documents")
            .file(new MockMultipartFile("file", CLIENT_FILE_NAME, contentType, bytes));
    request.param("kind", kind).with(csrf().asHeader());
    return request;
  }

  private static byte[] oversizedPdf() {
    byte[] bytes = new byte[TEN_MB + 1];
    System.arraycopy(
        "%PDF-1.7\n".getBytes(java.nio.charset.StandardCharsets.US_ASCII), 0, bytes, 0, 9);
    return bytes;
  }

  private static UUID id(MvcResult result, String path) {
    try {
      return UUID.fromString(JsonPath.read(result.getResponse().getContentAsString(), path));
    } catch (java.io.UnsupportedEncodingException e) {
      throw new AssertionError(e);
    }
  }
}
