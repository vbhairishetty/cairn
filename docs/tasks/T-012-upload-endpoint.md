---
id: T-012
title: Add the upload endpoint with limits, generated storage and SHA-256 dedupe
status: IN_PROGRESS
complexity: high
risk: high
agent: sde2-implementer
modules: [documents, web]
branch: feat/T-012-upload-endpoint
depends_on: [T-003, T-005, T-013]
design_refs: ["docs/designs/cairn.md#4-architecture", "docs/designs/cairn.md#5-data-model", "docs/designs/cairn.md#7-api", "docs/designs/cairn.md#8-privacy-reliability-testing-cicd-observability-and-git"]
threats: [TM-01, TM-08]
---

# T-012: Add the upload endpoint with limits, generated storage and SHA-256 dedupe

## Goal

Let a user upload an SBC PDF safely: hostile or oversized files are rejected, the file is stored
under a generated name, the same file is one document, and an extraction job is queued.

## Context

Design facts:
- `POST /api/v1/documents`, multipart `file` and `kind` (sbc, dental, vision, brochure).
  `202` with `documentId` and `jobId` for a new file. `200` with the existing ids when the same
  SHA-256 was uploaded before: a failed job is re-queued, and a document with no job gets one.
  Two concurrent uploads of the same file end with one document (the unique constraint decides;
  the loser returns `200`). `409` if the same file was uploaded with a different `kind`. `413`
  over 10 MB, `415` not a PDF, `422` over 50 pages.
- Limits: 10 MB, 50 pages, PDF magic bytes (`%PDF-`) and content type checked, parsing under a
  30-second timeout, files stored under generated names in the configured data directory; the
  user's file name is never stored or used in a path.
- `documents.document` exists (T-003). `web` asks `documents` to store the file, then asks
  `jobs` to enqueue (`JobQueue.enqueue`, T-013). Enqueue is idempotent, so a crash between the
  two calls is fixed by uploading again.
- Page counting needs Apache PDFBox 3 (in the tech stack). An encrypted PDF is rejected with
  `422` and problem detail code `encrypted_pdf`.
- Errors are RFC 9457 problem details with no stack traces, paths or document text.
- Spring Web and Spring Security enter the build here. Spring Security's default login, basic
  auth and generated password are off (single user, no login, design section 8). CSRF stays on
  with Spring's defaults, and the tests send a token (`.with(csrf())`); T-014 adds the cookie
  token, the `X-XSRF-TOKEN` header, the Host check and the security headers.

## Acceptance criteria

1. Given a valid public SBC PDF and `kind=sbc`, Then the response is `202` with `documentId`
   and `jobId`, a `documents.document` row exists with the SHA-256, bytes and page count, the
   file is stored under a generated name in the data directory, and one extract job is queued.
2. Given the same file again, Then `200` with the same ids. If its job had failed, it is
   re-queued. A different `kind` returns `409`.
3. Given two concurrent uploads of the same new file, Then one document and one job exist and
   one response is `202`, the other `200`.
4. Given a file over 10 MB, Then `413` before the whole body is stored. Given a file whose
   first bytes are not `%PDF-` (whatever its content type), Then `415`. Given a PDF with 51
   pages, Then `422` `too_many_pages`. Given an encrypted PDF, Then `422` `encrypted_pdf`.
   Given a PDF that takes longer than the 30-second limit to open, Then `422` `parse_timeout`
   (the test uses a configurable shorter limit).
5. Given any rejected upload, Then no row and no file remain, and no temporary file is left.
6. Given any upload, Then the stored name and every path are built from generated IDs only;
   the client's file name appears nowhere (database, disk, logs, responses).
7. Given the data directory, Then it comes from a validated `@ConfigurationProperties` record
   and the app fails at startup if it is missing or not writable.
8. Given an error response, Then it is a problem detail with a code and no stack trace, path,
   file name or document text.

## Out of scope

- CSRF, the Host check and security headers (T-014). Extraction (extract cards).
- Delete everything and re-extract (their own cards).

## Files

| Action | Path | Purpose |
| --- | --- | --- |
| modify | `pom.xml` | `spring-boot-starter-web`, `spring-boot-starter-security`, `spring-boot-starter-validation`, `org.apache.pdfbox:pdfbox` (BOM or explicit pinned version) |
| create | `src/main/java/app/cairn/documents/DocumentStore.java` and records | public API: store, find by id |
| create | `src/main/java/app/cairn/documents/internal/...` | repository, file store behind an interface, PDF inspection with timeout |
| create | `src/main/java/app/cairn/web/...` | upload controller, problem-detail handler, security config (no login) |
| create | tests under `src/test/java/app/cairn/documents/` and `web/` | see below |

## Public API

```java
public interface DocumentStore {
  StoredDocument store(DocumentKind kind, InputStream pdf, long declaredBytes); // validates, dedupes
  Optional<StoredDocument> find(UUID documentId);
}
public record StoredDocument(UUID id, DocumentKind kind, String sha256, long bytes, int pageCount, boolean created) {}
```

The implementer may refine the shape; returning IDs and value types only, never paths or text
(T-002 security S1).

## Data

- `documents.document` (T-003). No new table.
- Events: none (enqueue is a direct call, design section 4).

## Tests required

| Test | Level | Covers |
| --- | --- | --- |
| `UploadApiTest` (MockMvc) | API | 1, 2, 4, 8 |
| `UploadLimitsSecurityTest` (oversized, fake PDF, 51 pages, encrypted, slow parse) | security (TM-01) | 4, 5 |
| `DocumentDedupeIT` (concurrent same-file uploads) | integration | 2, 3 |
| `DocumentStoreIT` (row, file, no leftovers on failure) | integration | 1, 5, 6 |
| `DataDirectoryPropertiesTest` | unit | 7 |

Fixture PDFs are synthetic, generated in the test with PDFBox (for example 51 blank pages, an
encrypted file); the Kaiser fixture is used only if the fetch script has run, never required.

## Security and privacy

- Trust boundaries touched: uploaded files, HTTP requests.
- Threats: TM-01 (tested here, status to `tested`), TM-08 (no file names or text in logs and
  responses).
- Personal data: the PDF is personal data; it is stored only in the data directory.

## Gates

All gates in `/verify-gates` pass.

## Definition of done

- [ ] Every acceptance criterion has a passing test
- [ ] Gates pass, verified by the orchestrator
- [ ] Independent review: APPROVE
- [ ] Security review: PASS
- [ ] CI green on the pull request
- [ ] Director merged the pull request

## Open questions

- none
