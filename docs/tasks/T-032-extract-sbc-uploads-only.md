---
id: T-032
title: Create an extraction job only for SBC uploads
status: IN_PROGRESS
complexity: low
risk: medium
agent: sde1-implementer
modules: [web]
branch: feat/T-032-extract-sbc-uploads-only
depends_on: []
design_refs: ["docs/designs/cairn.md#7-api-cli-and-ui", "docs/designs/cairn.md#4-architecture"]
threats: []
---

# T-032: Create an extraction job only for SBC uploads

## Goal

Uploads of kind `dental`, `vision` or `brochure` are stored for manual entry and get no
extraction job, so they no longer fail as `not_an_sbc` (director decision (a), 2026-12-05).

## Context

- `web.internal.DocumentUploads.upload` stores the file, then calls
  `jobs.enqueue(JobType.EXTRACT, document.id())` for every kind, and re-queues a failed job when
  the same file is uploaded again. `UploadResponse(documentId, jobId)` is the 202/200 body.
- Since T-027 the extraction child refuses a document with fewer than 2 of the 3 required SBC
  headings (`not_an_sbc`, not retried), so every non-SBC upload ends with a failed job. Dental and
  vision parsing were cut from v0.1.0 (manual entry kept).
- Design section 7 says `POST /api/v1/documents` returns `documentId` and `jobId`.

## Acceptance criteria

1. Given an upload of kind `sbc`, Then behavior is unchanged: a new file gets a job (`202` with
   `documentId` and `jobId`); the same file again returns `200` with the same ids and re-queues a
   failed job.
2. Given an upload of kind `dental`, `vision` or `brochure`, Then the file is stored with its kind,
   no job is created, and the response is `202` (new) or `200` (same file again) with `documentId`
   and `jobId` as JSON `null`.
3. Given the same file uploaded first as `sbc` and then as another kind (or the reverse), Then the
   existing `409` `kind_conflict` behavior is unchanged.
4. Given design section 7's `POST /api/v1/documents` row, Then it says only `sbc` uploads get an
   extraction job and other kinds are stored for manual entry with `jobId: null`.
5. Given `GET /api/v1/jobs/{id}`, Then nothing changes (a non-SBC upload has no job id to ask
   for).

## Out of scope

- Manual entry of dental and vision plans (later cards).
- Re-extraction endpoint behavior for non-SBC documents (the re-extract card).

## Files

| Action | Path | Purpose |
| --- | --- | --- |
| modify | `src/main/java/app/cairn/web/internal/DocumentUploads.java` | enqueue only for `sbc` |
| modify | `src/test/java/app/cairn/web/internal/UploadApiTest.java` (or the existing upload tests) | criteria 1 to 3 |
| modify | `docs/designs/cairn.md` | section 7 row |

## Public API

none (response shape unchanged; `jobId` may be `null`).

## Data

- None.

## Tests required

| Test | Level | Covers criteria |
| --- | --- | --- |
| `DocumentUploadsTest` (each kind: job or no job; same file again) | unit | 1, 2 |
| `UploadApiTest` additions (`dental` returns `202` with `jobId: null`; no job row exists) | API / integration | 2, 3, 5 |

## Security and privacy

- Trust boundaries touched: uploaded files (unchanged limits; fewer PDFs reach the extraction
  child).
- Threats: none new. Personal data: none new.

## Gates

All gates in `/verify-gates` must pass.

## Definition of done

- [ ] Every acceptance criterion has a passing test
- [ ] Gates pass, verified by the orchestrator
- [ ] Independent review: APPROVE
- [ ] Security review: PASS
- [ ] CI green on the pull request
- [ ] Director merged the pull request

## Open questions

- none
