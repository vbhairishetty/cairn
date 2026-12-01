package app.cairn.web.internal;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import app.cairn.jobs.JobErrorCode;
import app.cairn.jobs.JobQueue;
import app.cairn.jobs.JobStatus;
import app.cairn.jobs.JobType;
import app.cairn.jobs.JobView;
import java.time.Duration;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

class JobControllerApiTest {

  private static final UUID FAILED_JOB = UUID.fromString("00000000-0000-0000-0000-0000000000f1");
  private static final UUID QUEUED_JOB = UUID.fromString("00000000-0000-0000-0000-0000000000a1");
  private static final UUID DOCUMENT = UUID.fromString("00000000-0000-0000-0000-0000000000d1");

  private final MockMvc mvc =
      MockMvcBuilders.standaloneSetup(
              new JobController(
                  new StubJobQueue(
                      Map.of(
                          FAILED_JOB,
                          new JobView(
                              FAILED_JOB,
                              JobType.EXTRACT,
                              DOCUMENT,
                              JobStatus.FAILED,
                              1,
                              JobErrorCode.NEEDS_OCR),
                          QUEUED_JOB,
                          new JobView(
                              QUEUED_JOB, JobType.EXTRACT, DOCUMENT, JobStatus.QUEUED, 0, null)))))
          .build();

  @Test
  void knownJobReturnsItsStatusAttemptsAndErrorCode() throws Exception {
    mvc.perform(get("/api/v1/jobs/{id}", FAILED_JOB))
        .andExpect(status().isOk())
        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
        .andExpect(jsonPath("$.id").value(FAILED_JOB.toString()))
        .andExpect(jsonPath("$.type").value("extract"))
        .andExpect(jsonPath("$.documentId").value(DOCUMENT.toString()))
        .andExpect(jsonPath("$.status").value("failed"))
        .andExpect(jsonPath("$.attempts").value(1))
        .andExpect(jsonPath("$.errorCode").value("needs_ocr"));
  }

  @Test
  void jobWithoutAFailedAttemptHasANullErrorCode() throws Exception {
    mvc.perform(get("/api/v1/jobs/{id}", QUEUED_JOB))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.status").value("queued"))
        .andExpect(jsonPath("$.attempts").value(0))
        .andExpect(jsonPath("$.errorCode").value(nullValue()));
  }

  @Test
  void unknownJobReturns404ProblemDetail() throws Exception {
    mvc.perform(get("/api/v1/jobs/{id}", UUID.fromString("00000000-0000-0000-0000-000000000999")))
        .andExpect(status().isNotFound())
        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
        .andExpect(jsonPath("$.status").value(404))
        .andExpect(jsonPath("$.detail").value("job not found"));
  }

  @Test
  void unknownJobIs404NotFoundWithCodeAndNoPath() throws Exception {
    mvc.perform(get("/api/v1/jobs/{id}", UUID.fromString("00000000-0000-0000-0000-000000000999")))
        .andExpect(status().isNotFound())
        .andExpect(jsonPath("$.code").value("not_found"))
        .andExpect(jsonPath("$.instance").value("about:blank"))
        .andExpect(content().string(not(containsString("00000000-0000-0000-0000-000000000999"))));
  }

  @Test
  void malformedIdReturns400() throws Exception {
    mvc.perform(get("/api/v1/jobs/{id}", "not-a-uuid")).andExpect(status().isBadRequest());
  }

  /** Answers status from a fixed map; the controller uses nothing else. */
  private record StubJobQueue(Map<UUID, JobView> views) implements JobQueue {

    @Override
    public Optional<JobView> status(UUID jobId) {
      return Optional.ofNullable(views.get(jobId));
    }

    @Override
    public UUID enqueue(JobType type, UUID documentId) {
      throw new UnsupportedOperationException();
    }

    @Override
    public void requeue(UUID jobId) {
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
