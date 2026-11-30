---
id: T-013
title: Add the job queue and worker with SKIP LOCKED, leases and retries
status: IN_PROGRESS
complexity: high
risk: high
agent: sde2-implementer
modules: [jobs]
branch: feat/T-013-job-queue-worker
depends_on: [T-003]
design_refs: ["docs/designs/cairn.md#4-architecture", "docs/designs/cairn.md#5-data-model", "docs/designs/cairn.md#8-privacy-reliability-testing-cicd-observability-and-git"]
threats: [TM-08]
---

# T-013: Add the job queue and worker with SKIP LOCKED, leases and retries

## Goal

Run extraction in the background with a Postgres queue that never runs one job twice at the
same time, retries failures that a retry can fix, and recovers jobs from a crashed worker.

## Context

Design facts (sections 4, 5 and 8, ADR 0003):
- `jobs.job`: `id`, `type` (extract), `document_id`, `status` (queued, running, done, failed),
  `attempts`, `next_run_at`, `locked_at`, `locked_by`, `last_error_code`, `created_at`,
  `updated_at`. Unique (`type`, `document_id`); index on (`status`, `next_run_at`).
- Enqueue is idempotent: one job per type and document.
- At most 3 attempts in total, waiting 30 seconds, then 2 minutes. `needs_ocr`, `not_an_sbc`,
  `too_many_pages`, `encrypted_pdf` and `parse_timeout` fail at once; `internal_error` (any
  other exception) is retried.
- A running job whose lease (`locked_at`) is older than 10 minutes goes back to the queue.
- `extract` implements a `JobHandler` interface from `jobs` (ADR 0003); `jobs` never depends on
  `extract`. The handler runs inside the job's processing; its result decides done, retry or
  failed.
- Delete everything (a later card) asks `jobs` to pause the worker and wait up to 60 seconds.
  This card adds pause and resume to the API so that card can use them.
- `last_error_code` is a code, never document text. Inject `java.time.Clock`.

## Acceptance criteria

1. Given `enqueue(type, documentId)` called twice for the same pair, Then one row exists and
   both calls return the same job id. Two concurrent calls also end with one row.
2. Given a queued job whose `next_run_at` has passed, When the worker polls, Then it claims the
   job with `FOR UPDATE SKIP LOCKED`, sets `running`, `locked_at` and `locked_by`, and calls
   the `JobHandler` registered for the type. Two workers polling at once never claim the same
   job.
3. Given the handler returns success, Then the job is `done` with `locked_at` cleared.
4. Given the handler fails with a non-retryable code (the five listed), Then the job is
   `failed` at once with that `last_error_code`, after one attempt.
5. Given the handler throws any other exception, Then the job is re-queued with
   `last_error_code = internal_error` and `next_run_at` 30 seconds later, then 2 minutes later;
   after the third failed attempt it is `failed`. The exception message is never stored or
   logged with document text.
6. Given a `running` job whose `locked_at` is older than 10 minutes, When the worker polls, Then
   the job returns to `queued` and runs again (the attempt counts).
7. Given `requeue(jobId)` on a `failed` job (used by upload dedupe and re-extract), Then it is
   `queued` with `attempts = 0`. On a `running` job it is refused.
8. Given `pause()`, Then the worker claims no new job; `awaitIdle(Duration)` returns true when
   no job is running within the timeout and false otherwise; `resume()` restarts claiming.
9. Given `status(jobId)`, Then it returns the job's status, attempts and `last_error_code`, and
   `GET /api/v1/jobs/{id}` returns them as JSON (`404` for an unknown id).
10. Given the worker, When it is configured, Then the poll interval and the lease length come
    from a validated `@ConfigurationProperties` record with the design's defaults.

## Out of scope

- The extraction handler itself (extract cards).
- Delete everything (its own card).
- Metrics such as `cairn_jobs_total` (observability card).

## Files

| Action | Path | Purpose |
| --- | --- | --- |
| create | `src/main/resources/db/migration/jobs/V202611301000__jobs_create_job.sql` | `jobs.job` with its constraints and index |
| modify | `src/main/resources/application.yml` | add the `jobs` schema and migration folder |
| create | `src/main/java/app/cairn/jobs/JobQueue.java` | public API: enqueue, requeue, status, pause, resume, awaitIdle |
| create | `src/main/java/app/cairn/jobs/JobHandler.java`, `JobType.java`, `JobStatus.java`, `JobOutcome.java`, `JobErrorCode.java` | public types |
| create | `src/main/java/app/cairn/jobs/internal/...` | repository (`JdbcClient`), worker, scheduler, properties |
| create | `src/main/java/app/cairn/web/JobController.java` (or in `web.internal`) | `GET /api/v1/jobs/{id}` |
| create | tests under `src/test/java/app/cairn/jobs/` and `web/` | see below |

## Public API

```java
public interface JobQueue {
  UUID enqueue(JobType type, UUID documentId);   // idempotent
  void requeue(UUID jobId);                      // failed -> queued, attempts = 0
  Optional<JobView> status(UUID jobId);
  void pause();
  void resume();
  boolean awaitIdle(Duration timeout);
}

public interface JobHandler {
  JobType type();
  JobOutcome handle(UUID documentId);            // success or failure with a JobErrorCode
}
```

`JobView` is a record (id, type, documentId, status, attempts, lastErrorCode). The exact shape
may be refined by the implementer; any change is reported.

## Data

- `jobs.job` as above, in schema `jobs`, migration in `db/migration/jobs/`.
- Events: none.

## Tests required

| Test | Level | Covers |
| --- | --- | --- |
| `JobQueueIT` (Testcontainers) | integration | 1, 3, 4, 5, 7, 9 |
| `JobClaimIT`: two workers race on the same queue with a latch, one claim each job | integration | 2 |
| `JobLeaseIT` with a fixed `Clock` | integration | 6 |
| `JobWorkerPauseIT` | integration | 8 |
| `RetryPolicyTest` (attempt number to delay and terminal state, table) | unit | 5 |
| `JobControllerApiTest` (MockMvc) | API | 9 |
| `JobsPropertiesTest` | unit | 10 |

No `Thread.sleep`; Awaitility and a fixed `Clock` only.

## Security and privacy

- Trust boundaries touched: none new; the API returns IDs and codes only.
- Threats: TM-08 (no document text or exception messages in `last_error_code` or logs).

## Gates

All gates in `/verify-gates` pass. `jobs` has no core coverage threshold; aim for 80%.

## Definition of done

- [ ] Every acceptance criterion has a passing test
- [ ] Gates pass, verified by the orchestrator
- [ ] Independent review: APPROVE
- [ ] Security review: PASS
- [ ] CI green on the pull request
- [ ] Director merged the pull request

## Open questions

- none
