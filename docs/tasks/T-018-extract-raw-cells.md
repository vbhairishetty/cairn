---
id: T-018
title: Store raw cells and publish CellsExtracted from the extraction job
status: IN_PROGRESS
complexity: high
risk: medium
agent: sde2-implementer
modules: [extract, documents, jobs]
branch: feat/T-018-extract-raw-cells
depends_on: []
design_refs: ["docs/designs/cairn.md#4-architecture", "docs/designs/cairn.md#5-data-model", "docs/adr/0003-extract-implements-job-handler.md"]
threats: [TM-08]
---

# T-018: Store raw cells and publish CellsExtracted from the extraction job

## Goal

When an upload's extraction job runs, the cells an extractor returns are stored in
`extract.raw_cell` as one set per document and `CellsExtracted` is published in the same
transaction, so the normalize cards have real input and any failure leaves the previous data
untouched. The extractor that opens the PDF is an interface here; the isolated PDF process
that implements it is T-019.

## Context

- `jobs` runs a job by calling the `JobHandler` for its `JobType` (`JobType.EXTRACT` exists;
  ADR 0003). `JobOutcome.failure(JobErrorCode)` reports a failure; `internal_error` is retried,
  the other codes fail at once (design section 8). The `JobHandler` Javadoc requires a handler
  to be safe when a timed-out or stopped call for the same document is still running. The
  worker already logs `jobId` and `documentId` for every outcome.
- `JobWorker` refuses two handlers for one type. The jobs integration tests
  (`JobsIntegrationTest`, used by `JobQueueIT`, `JobClaimIT`, `JobLeaseIT`, and
  `JobWorkerPauseIT`, `JobWorkerResilienceSecurityTest`) load the full application with
  `JobsTestConfiguration`, which registers `ScriptedJobHandler` for `EXTRACT`.
- `documents` stores PDFs under generated names: `DefaultDocumentStore` with
  `DocumentRepository` (rows, including the storage name) and `FileStore`/`LocalFileStore`
  (files; `LocalFileStore` validates the generated `STORED_NAME` pattern). Root-package APIs
  return IDs and value types, never file paths (T-002 security S1).
- Migrations are named `V<yyyyMMddHHmm>__<module>_<what>.sql` in the module's folder, and each
  module's schema and folder are added to `spring.flyway.schemas` and `locations`.
- Director decision 2026-12-02: an extraction child that runs out of memory fails the job with a
  new non-retryable code `decompression_limit` (the upload's name for the same cause).

## Acceptance criteria

1. Given the migration `db/migration/extract/V202612021000__extract_create_raw_cell.sql`, When
   Flyway runs, Then the `extract` schema has `raw_cell` with `id uuid primary key`,
   `document_id uuid not null`, `page int not null check (page between 1 and 50)` (50 is the
   upload page limit; a comment says so), `section text not null` checked against header,
   important_questions, services, excluded_services, coverage_examples, other,
   `row_idx int not null check (row_idx between 0 and 9999)`,
   `col_idx int not null check (col_idx between 0 and 99)`, `raw_text text not null`,
   `bbox jsonb null`, a unique constraint on (`document_id`, `page`, `section`, `row_idx`,
   `col_idx`), the design's index on `document_id`, and no foreign key into another schema.
   `application.yml` lists the schema and folder.
2. Given a stored document, When `DocumentStore.open(documentId)` is called, Then it returns a
   stream of exactly the stored bytes, which the caller closes; an unknown id gives
   `Optional.empty()`; a storage name that fails `STORED_NAME`, a missing file, or any other
   `IOException` throws `DocumentStorageException` with a fixed message and no path. No public
   method or record component in `documents` returns a `Path`, a `File` or the storage name.
3. Given an `extract` job and a fake `CellExtractor` that returns 3 valid cells, When the worker
   runs the job, Then it ends `done`, the document has exactly those 3 rows (fresh ids), and one
   `CellsExtracted(documentId)` was published inside the transaction after the insert: a
   synchronous `@EventListener` in the test sees the 3 rows and an active transaction.
4. Given the job run again with a different valid set of 2 cells, Then the document has exactly
   those 2 rows. Rows are replaced as a set, never updated, and only on success.
5. Given two calls for the same document released together (a stuck call and its retry), When
   both finish, Then both succeed, the document holds exactly one call's set, and two events
   were published (one per commit; listeners are idempotent). The transaction first runs
   `set local lock_timeout = '30s'`, then takes `pg_advisory_xact_lock(<namespace>,
   hashtext(document_id::text))` with a fixed namespace constant for `extract`, before deleting.
   Without the lock the test fails on the unique constraint.
6. Given a `CellsExtracted` listener that throws, When the job runs, Then the transaction rolls
   back, the document's previous rows are unchanged, and the outcome is `internal_error`.
7. Given the handler, Then it owns the transaction through a separate `RawCellWriter` bean
   (`@Transactional`, holds `ApplicationEventPublisher`), so there is no self-invocation; the
   handler calls it outside any transaction after the extractor returns. Inside the
   transaction it takes `pg_advisory_xact_lock_shared(<namespace>, 0)`, then the per-document
   lock (criterion 5), then re-checks that the document still exists through
   `DocumentStore.find`; if not, it writes and publishes nothing. `RawCells.deleteAll()` takes
   `pg_advisory_xact_lock(<namespace>, 0)` before deleting, so it waits for any writer that
   already passed the re-check, and a writer that starts after it sees the document gone (the
   delete-everything card deletes document rows and commits before calling `deleteAll()`).
8. Given an interrupted handler thread or a call past its deadline (the worker timed it out),
   When the extractor returns, Then the handler checks the interrupt flag before calling the
   writer, writes nothing, restores the flag, and returns `internal_error`. The window for a late
   commit is narrowed to the commit itself: if the worker's time limit passes between the last
   interrupt check and the commit, the job is recorded as failed while a complete, valid set is
   committed; a later run (for example a re-upload) replaces it. This residual risk is accepted (director, 2026-12-02) and
   recorded in ADR 0007 and TM-18.
9. Given the cells, Then before the transaction the handler rejects: an empty list, duplicate
   (page, section, row, col), page outside 1..50, row outside 0..9999, col outside 0..99, a
   section not in `CellSection`, a null cell, null or empty text, text over 2,000 characters,
   text containing U+0000 or an unpaired surrogate, and a `bbox` with a NaN or infinite
   component (`bbox` itself may be null). Rejection is `internal_error` with a fixed message.
10. Given each outcome, Then the handler maps it as follows and keeps the previous rows on
    every failure:

    | Condition | Outcome | Retried |
    | --- | --- | --- |
    | valid cells, committed | success | - |
    | no document row, before or inside the transaction | `internal_error` | yes (design section 8: any other failure; the attempt cap ends it) |
    | storage failure from `open` | `internal_error` | yes |
    | `Refused(NEEDS_OCR)`, `Refused(NOT_AN_SBC)`, `Refused(ENCRYPTED_PDF)`, `Refused(TOO_MANY_PAGES)`, `Refused(DECOMPRESSION_LIMIT)`, `Refused(PARSE_TIMEOUT)` | that code | no |
    | invalid cells (criterion 9) | `internal_error` | yes |
    | interrupted or past deadline (criterion 8) | `internal_error` | yes |
    | lock timeout, database error, listener exception | `internal_error` | yes |
    | any other exception from the extractor | `internal_error` | yes |

    `Refused` accepts only the six codes above (checked in its constructor).
11. Given `JobErrorCode`, Then it has `DECOMPRESSION_LIMIT("decompression_limit", false)`; the
    migration `db/migration/jobs/V202612021010__jobs_allow_decompression_limit.sql` drops
    `job_last_error_code_check` and adds it with the new code; a job failed with it reads back
    with that code, an unknown code is still rejected, and the design's section 8 list and any
    code list in `web` name it.
12. Given `extract`'s public API, Then `RawCells.deleteAll()` removes every `raw_cell` row (for
    the delete-everything card), implemented in `extract.internal`. Given a writer paused after
    its re-check, When the document row is deleted and `deleteAll()` runs, Then once the writer
    finishes no row is left.
13. Given any failure, including an extractor or listener exception whose message holds
    fixture cell text, Then no log line, exception message or logged cause carries cell text or
    a file name. The handler logs one line, `extraction finished` or `extraction failed`, with
    `documentId`, `cellCount` (0 on failure), `outcome` (`done` or the error code) and
    `durationMs`; the worker's own line carries `jobId`.
14. Given the jobs integration tests, Then they still load, because the real handler is
    registered only when `cairn.extract.handler-enabled` is true (default true) and
    `JobsIntegrationTest` and the other jobs test setups set it to false.
15. Given no real `CellExtractor` yet, Then `UnavailableCellExtractor`, a plain `@Component`,
    throws a fixed-message exception, so jobs fail as `internal_error` until T-019 adds the real
    one; T-019 deletes the placeholder and its test. Between the two merges, uploads end with a failed extraction job;
    this is accepted.

## Out of scope

- Opening PDFs and the isolated process (T-019).
- Section detection, tables and stitching (later cards).
- A `CellsExtracted` listener and read access to cells for normalize (the normalize card adds a
  read method to `RawCells`).
- Retention: `raw_cell` lives until re-extraction or delete-everything; the 30-day job rule in
  `data-and-privacy.md` covers job rows, not cells.

## Files

| Action | Path | Purpose |
| --- | --- | --- |
| create | `src/main/resources/db/migration/extract/V202612021000__extract_create_raw_cell.sql` | schema, table |
| create | `src/main/resources/db/migration/jobs/V202612021010__jobs_allow_decompression_limit.sql` | widen the check |
| create | `src/main/java/app/cairn/extract/CellsExtracted.java`, `RawCells.java` | public API, with Javadoc |
| create | `src/main/java/app/cairn/extract/internal/CellExtractor.java`, `ExtractionResult.java`, `ExtractedCell.java`, `CellSection.java`, `Bbox.java` | extractor contract |
| create | `src/main/java/app/cairn/extract/internal/ExtractionJobHandler.java` | `JobHandler`, validation, mapping |
| create | `src/main/java/app/cairn/extract/internal/RawCellWriter.java` | transaction, lock, re-check, replace, publish |
| create | `src/main/java/app/cairn/extract/internal/RawCellRepository.java`, `DefaultRawCells.java` | batch insert, delete (`JdbcClient`) |
| create | `src/main/java/app/cairn/extract/internal/UnavailableCellExtractor.java` | placeholder until T-019 |
| modify | `src/main/java/app/cairn/documents/DocumentStore.java`, `internal/DefaultDocumentStore.java`, `FileStore.java`, `LocalFileStore.java`, `DocumentRepository.java` | `open` |
| modify | `src/main/java/app/cairn/jobs/JobErrorCode.java` | new code |
| modify | `src/test/java/app/cairn/jobs/internal/JobsIntegrationTest.java` and the jobs test setups that load the app | disable the real handler |
| modify | `src/main/resources/application.yml`, `docs/designs/cairn.md` (section 8), `docs/threat-model.md` (TM-08) | |
| create | `docs/adr/0007-raw-cell-storage-and-extractor-contract.md` | new public API (`open`, `RawCells`, `CellsExtracted`), the new code, the extractor contract |

## Public API

```java
// documents: caller closes the stream
Optional<InputStream> open(UUID documentId);
// extract
public record CellsExtracted(UUID documentId) {}
public interface RawCells { void deleteAll(); }
// jobs
DECOMPRESSION_LIMIT("decompression_limit", false)
// extract.internal (not public API)
interface CellExtractor {
  // documentId is for the work file name only; the caller closes pdf; may throw RuntimeException
  ExtractionResult extract(UUID documentId, InputStream pdf);
}
sealed interface ExtractionResult {
  record Cells(List<ExtractedCell> cells) implements ExtractionResult {} // List.copyOf
  record Refused(JobErrorCode code) implements ExtractionResult {}      // six codes only
}
enum CellSection { HEADER, IMPORTANT_QUESTIONS, SERVICES, EXCLUDED_SERVICES, COVERAGE_EXAMPLES, OTHER }
record Bbox(double x0, double y0, double x1, double y1) {} // stored as [x0,y0,x1,y1]
record ExtractedCell(int page, CellSection section, int row, int col, String text, Bbox bbox) {}
```

## Data

- Tables and migrations: `extract.raw_cell`; a `jobs` migration widening `last_error_code`.
- Events published: `CellsExtracted(documentId)`, once per successful commit. Consumed: none.
- Inserts are batched (`JdbcClient` or `JdbcTemplate.batchUpdate`, 500 rows a batch).

## Tests required

| Test | Level | Covers criteria |
| --- | --- | --- |
| `RawCellMigrationIT` | integration | 1 |
| `DocumentStoreIT#openReturnsTheStoredBytes`, `#openUnknownIdIsEmpty`, `#openMissingFileThrowsWithoutAPath`, fake `FileStore` that throws | integration | 2 |
| `DocumentsApiHasNoPathsTest` (reflection over `documents` root types) | architecture | 2 |
| `ExtractionJobIT` (worker, fake extractor, in-transaction listener) | integration | 3, 4 |
| `ExtractionRollbackIT` (throwing listener; document deleted before commit) | integration | 6, 7 |
| `ExtractionJobConcurrencyIT` (two calls released by a latch; 20,000-cell set) | integration | 5 |
| `ExtractionJobHandlerTest` (parameterized: mapping table, validation rules, interrupt) | unit | 8, 9, 10 |
| `JobErrorCodeTest` (created), `JobQueueIT#decompressionLimitIsStoredAndNotRetried`, `#unknownErrorCodeIsRejected` | unit, integration | 11 |
| `RawCellsIT#deleteAllRemovesEveryRow`, `#deleteAllWaitsForAWriterPastItsRecheck` | integration | 7, 12 |
| `LogPrivacyTest` extended: extractor and listener exceptions carrying fixture text | security | 13 |
| existing jobs ITs (unchanged, still green) | integration | 14 |
| `UnavailableCellExtractorTest` | unit | 15 |

## Security and privacy

- Trust boundaries touched: text extracted from documents (stored here).
- Threats: TM-08 (no cell text in logs or errors).
- Personal data: `raw_cell.raw_text` is document text and follows `data-and-privacy.md`. Test
  cells are obviously fake text. A late write after delete-everything is prevented by the
  shared and exclusive locks with the re-check (criteria 7 and 12) and the interrupt check
  (criterion 8).

## Gates

All gates in `/verify-gates` must pass (Spotless, Error Prone, unit and integration tests,
Modulith verify, JaCoCo 70% overall).

## Definition of done

- [ ] Every acceptance criterion has a passing test
- [ ] Gates pass, verified by the orchestrator
- [ ] Independent review: APPROVE
- [ ] Security review: PASS
- [ ] CI green on the pull request
- [ ] Director merged the pull request

## Open questions

- none (director decisions of 2026-12-02 are recorded above)

## Notes

- New `raw_cell` ids each run mean normalize rebuilds its `source_cell_id` links on
  re-extraction; the normalize card owns that.
- Readiness reviews of 2026-12-02 shaped this card (first draft D3, D7 to D10, D15, D16; second
  draft R1 to R17).
