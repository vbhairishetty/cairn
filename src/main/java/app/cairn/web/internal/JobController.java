package app.cairn.web.internal;

import app.cairn.jobs.JobQueue;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Job status for the UI to poll. */
@RestController
@RequestMapping("/api/v1/jobs")
class JobController {

  private final JobQueue jobs;

  JobController(JobQueue jobs) {
    this.jobs = jobs;
  }

  @GetMapping("/{id}")
  ResponseEntity<?> status(@PathVariable UUID id) {
    return jobs.status(id)
        .<ResponseEntity<?>>map(view -> ResponseEntity.ok(JobStatusResponse.from(view)))
        .orElseGet(() ->
            ResponseEntity.of(
                    ProblemDetail.forStatusAndDetail(HttpStatus.NOT_FOUND, "job not found"))
                .build());
  }
}
