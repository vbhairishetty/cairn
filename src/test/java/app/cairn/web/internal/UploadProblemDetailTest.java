package app.cairn.web.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import app.cairn.documents.DocumentKind;
import app.cairn.documents.DocumentStore;
import app.cairn.documents.RejectionReason;
import app.cairn.documents.StoreResult;
import app.cairn.documents.StoredDocument;
import app.cairn.documents.UploadLimits;
import app.cairn.jobs.JobQueue;
import app.cairn.jobs.JobType;
import app.cairn.jobs.JobView;
import java.io.InputStream;
import java.time.Duration;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.request.ServletWebRequest;
import org.springframework.web.multipart.MaxUploadSizeExceededException;

/** Problem detail text follows the configured limits, not the design defaults. */
class UploadProblemDetailTest {

  private static final UploadLimits LIMITS =
      new UploadLimits(5L * 1024 * 1024, 7, Duration.ofSeconds(3));

  @ParameterizedTest
  @CsvSource({
    "FILE_TOO_LARGE, 413, the file is larger than 5 MB",
    "TOO_MANY_PAGES, 422, the PDF has more than 7 pages",
    "PARSER_BUSY, 503, other uploads were still being checked after waiting 3 seconds; try again shortly"
  })
  void refusalDetailUsesTheConfiguredLimits(RejectionReason reason, int status, String detail)
      throws Exception {
    mvc(reason)
        .perform(
            multipart("/api/v1/documents")
                .file(
                    new MockMultipartFile(
                        "file", "x.pdf", MediaType.APPLICATION_PDF_VALUE, new byte[] {1}))
                .param("kind", "sbc"))
        .andExpect(status().is(status))
        .andExpect(jsonPath("$.code").value(reason.code()))
        .andExpect(jsonPath("$.detail").value(detail));
  }

  @Test
  void containerSizeLimitDetailUsesTheConfiguredLimit() throws Exception {
    ApiExceptionHandler handler = new ApiExceptionHandler(new FixedStore(null));

    Object body =
        handler
            .handleException(
                new MaxUploadSizeExceededException(1),
                new ServletWebRequest(new MockHttpServletRequest()))
            .getBody();

    assertThat(body).hasFieldOrPropertyWithValue("detail", "the file is larger than 5 MB");
  }

  private static MockMvc mvc(RejectionReason reason) {
    FixedStore store = new FixedStore(new StoreResult.Rejected(reason));
    return MockMvcBuilders.standaloneSetup(
            new DocumentController(new DocumentUploads(store, new NoJobs()), store))
        .setControllerAdvice(new ApiExceptionHandler(store))
        .build();
  }

  private record FixedStore(StoreResult result) implements DocumentStore {
    @Override
    public StoreResult store(DocumentKind kind, InputStream pdf) {
      return result;
    }

    @Override
    public Optional<StoredDocument> find(UUID documentId) {
      return Optional.empty();
    }

    @Override
    public UploadLimits limits() {
      return LIMITS;
    }
  }

  private static final class NoJobs implements JobQueue {
    @Override
    public UUID enqueue(JobType type, UUID documentId) {
      throw new UnsupportedOperationException();
    }

    @Override
    public void requeue(UUID jobId) {
      throw new UnsupportedOperationException();
    }

    @Override
    public Optional<JobView> status(UUID jobId) {
      throw new UnsupportedOperationException();
    }

    @Override
    public void pause() {
      throw new UnsupportedOperationException();
    }

    @Override
    public void resume() {
      throw new UnsupportedOperationException();
    }

    @Override
    public boolean awaitIdle(Duration timeout) {
      throw new UnsupportedOperationException();
    }
  }
}
