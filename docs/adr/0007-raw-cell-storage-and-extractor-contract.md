# 0007. Store raw cells as one set per document behind an extractor contract

Status: Accepted
Date: 2026-12-02
Deciders: Director

## Context

T-018 gives `extract` its first real work: the extraction job's handler (ADR 0003) must store
the cells found in a PDF in `extract.raw_cell` and publish `CellsExtracted`, so the normalize
cards have input. Several choices here change public APIs or cross module lines:

- `extract` needs the stored PDF's bytes, but `documents` exposes no file access, and its root
  API must never hand out a path or a storage name (T-002 security S1).
- The PDF parser is a separate, isolated process (T-019). T-018 must be testable without it.
- A handler call that the worker timed out may still be running when the retry starts
  (`JobHandler` Javadoc), so two writers for one document can overlap.
- "Delete everything" must leave no cell behind, even if a writer is mid-transaction.
- An extraction child that runs out of memory needs a job error code; uploads already call
  the same cause `decompression_limit`.

## Options considered

### File access: `DocumentStore.open(UUID) -> Optional<InputStream>` (chosen)
- Pros: The caller gets bytes only. The path and storage name stay in `documents`, which
  checks the generated name and opens without following links. Fixed-text errors.
- Cons: The caller must close the stream.

### File access: return a `Path`
- Pros: The isolated extractor could pass it straight to the child.
- Cons: Breaks T-002 S1 and spreads data-directory knowledge to another module. Rejected.

### Concurrency: per-document advisory lock in the write transaction (chosen)
- Pros: A stuck call and its retry commit one after the other; each commit is a whole set.
  No schema change, no extra table.
- Cons: A second writer waits up to `lock_timeout` (30 seconds), then fails as
  `internal_error` and is retried.

### Concurrency: compare a version column or the job's lease before commit
- Pros: Would also reject the stale writer.
- Cons: A version per document needs a second table. Checking the lease does not close the
  late-commit window either: `extract` may use the `jobs` public API, but the worker records a
  timed-out job (`markFailed`) on its own thread after the time limit, so a lease check before
  commit still races with it. Only recording the job's result in the same transaction as the
  cells would close the window, and that changes ADR 0003.

## Decision

- `documents` adds `Optional<InputStream> open(UUID documentId)`; the caller closes the stream.
  An unknown id is empty; a bad storage name, missing file or read error is a
  `DocumentStorageException` with a fixed message.
- `extract` adds `CellsExtracted(UUID documentId)` (published once per successful commit, to
  synchronous listeners in the same transaction, ADR 0003) and `RawCells.deleteAll()`.
- The extractor contract stays internal to `extract`: `CellExtractor.extract(UUID, InputStream)
  -> ExtractionResult`, where the result is `Cells(List<ExtractedCell>)` or `Refused(code)`
  with one of six non-retryable codes. T-019 implements it; until then
  `UnavailableCellExtractor` fails every job as `internal_error`.
- The handler extracts outside any transaction, validates the cells (at most 20,000 cells,
  positions, sections, text length, U+0000, unpaired surrogates, finite boxes, no duplicates),
  checks the thread's
  interrupt flag, then calls `RawCellWriter`, a separate transactional bean. Inside one READ
  COMMITTED transaction (whatever the session default, so the re-check sees a deletion made
  while the writer waited) the writer sets `lock_timeout` to 30 seconds, takes
  `pg_advisory_xact_lock_shared(writers, 0)`, then `pg_advisory_xact_lock(document,
  hashtext(document_id::text))`, re-checks that the document exists through
  `DocumentStore.find`, deletes the document's cells, inserts the new set in batches of 500,
  publishes `CellsExtracted`, and checks the interrupt flag once more before commit.
  `writers` and `document` are two different constants in `RawCellRepository`
  (`WRITERS_LOCK_NAMESPACE`, `DOCUMENT_LOCK_NAMESPACE`), so no document key can equal the
  writers' key.
- `RawCells.deleteAll()` refuses to run inside a caller's transaction and runs its own READ
  COMMITTED transaction. It sets `lock_timeout` to 30 seconds and takes
  `pg_advisory_xact_lock(writers, 0)` before deleting, so it waits for any writer past its
  re-check; if a writer holds the lock longer, it fails with a fixed-message
  `ExtractionException` ("raw cells are busy"). Delete-everything removes and commits the
  document rows first, so a writer that starts later finds its document gone and writes
  nothing.
- `jobs` adds `JobErrorCode.DECOMPRESSION_LIMIT("decompression_limit", false)`, with a
  migration that re-creates `job_last_error_code_check`.
- `cairn.extract.handler-enabled` (default true) registers the handler; tests that bring their
  own extract handler turn it off, since the worker refuses two handlers for one type.

## Consequences

- Positive: Every committed set is complete and from one call; a failure at any step keeps the
  previous set. `documents` still hands out no paths. T-019 only implements one interface.
- Negative or accepted risks: Re-extraction gives cells new ids, so normalize rebuilds its
  `source_cell_id` links (the normalize card owns that). The interrupt check before commit
  narrows, but cannot close, the window in which the worker's time limit passes between the
  check and the commit; the job is then recorded as `parse_timeout` while a complete, valid
  set is committed. Between the T-018 and T-019
  merges every upload ends with a failed extraction job.
- Follow-ups: T-019 replaced `UnavailableCellExtractor` (see the addendum below). The delete-everything card calls
  `RawCells.deleteAll()` after committing the document deletions. The normalize card adds a
  read method to `RawCells`.

## Addendum: the isolated extractor (T-019, 2026-12-03)

- `IsolatedTextExtractor` is the one `CellExtractor` bean. It copies the stored PDF (at most the
  10 MB upload limit) to an owner-only `extract-<uuid>.part`, created with `CREATE_NEW` directly in
  the owner-only `cairn.extract.work-dir` (default `extract` in the data directory), and starts
  `TextExtractorMain` as a separate JVM: the same fixed flags as the upload inspector,
  `-Dpdfbox.fontcache=<work folder>` (so PDFBox saves its list of system fonts there, not in the
  user's home folder), the classpath with every entry made absolute, the main class directly or through Spring Boot's
  `PropertiesLauncher` in the executable jar, the work folder as working directory, an
  environment of only `LANG=C.UTF-8`, stdin closed and stderr discarded. It waits itself for
  `cairn.extract.parse-timeout` (30 seconds, 1 second to 2 minutes) while a named thread reads
  stdout up to `cairn.extract.max-output` (4 MB, 1 to 16 MB) plus one byte, then kills and waits
  for the child, closes and joins the reader, and deletes the copy, in that order.
- The child uses two named PDFBox stream engines, `PDFTextStripper` through one subclass
  (`TextLineStripper`) and `PDFGraphicsStreamEngine` through one subclass (`ShapeCollector`,
  T-028a, which boxes filled and stroked paths on pages with services lines, under subpath,
  point, operator and form-draw caps, and drops text-showing operators, so Type3 glyph outlines
  are never collected), and never renders or decodes images. A real child under a 64 MB heap
  returns the text beside a huge image in each placement tested: a Flate image XObject, an inline
  Flate image, an image in a form XObject, in a Type3 glyph, behind a soft mask or in a tiling
  pattern, an image whose `/Subtype` is a string, and JPX, JBIG2 (with globals) and DCT streams
  whose headers claim huge sizes. The real child collects shapes only on services pages, so the
  collector's proof is a test-only child (`ShapeCollectingMain`) with the same command and heap,
  which runs the collector on every page of each placement and returns shapes. Placements not in
  that list are not proven. It prints one token line (`needs_ocr` when the text averages under
  50 characters a page, `encrypted_pdf`, `too_many_pages`, or `not_an_sbc`) or 1 to 20,000 JSON
  lines of exactly `page`, `section`, `row`, `col`, `text` and `bbox`, one per visual line with
  column 0, except that services cells may be table cells, several to a row (T-028b). A services
  page is a table page when any services cell has `col` 1 or more, and the title row (service cell
  "Services You May Need") is the table's first row. Rows are numbered per page in printed order, so
  (row, col) still increases; a page the table reader refuses prints its services lines as before.
- Sections (T-027): the child tags each line with its SBC section by headings, in reading order
  (`SectionLocator`, pure and linear). It prints `not_an_sbc` and no cells when fewer than 2 of
  the 3 required headings are found: "Important Questions", "Common Medical Event" (detected
  through the `Services You May Need` column header printed beside it, or the phrase at a line
  start) and "Coverage Examples". The scan check runs first, so a scanned brochure is still
  `needs_ocr`. The parser maps the token to `not_an_sbc`, which is not retried.
- Exit table: 0 is the output; 3 (out of memory) is `decompression_limit`; 4 (the child's own
  deadline) and the parent's time limit are `parse_timeout`; 5 (unreadable PDF), any other exit,
  the output cap, a reader failure and any grammar or cap violation are one
  `ExtractionFailedException` with a fixed message and no cause, retried as `internal_error`.
- `ExtractorOutputParser` is strict: UTF-8 with `REPORT`, 16 KB a line, Jackson with strict
  duplicate detection, no trailing tokens, no scalar coercion, string length 8,000 and nesting
  depth 2, and field checks matching `raw_cell` (text already collapsed, no control characters,
  box numbers finite from 0 to 10,000, page never decreasing, (row, col) increasing within a
  page, row first, and unique positions). The page bound is the page limit the child was given,
  since the grammar carries no page count.
- The work folder holds only generated work files and `.pdfbox.cache`. Startup refuses an
  existing folder with anything else in it (fixed message) instead of changing a shared folder's
  permissions. The startup cleaner deletes only names matching the generated pattern and keeps
  the font cache, which lists system font files only, holds no document data, and spares each
  child a font scan; delete-everything may remove it, and the next child rebuilds it.
- Residual risk: the child runs as the same OS user and can read the data directory. It bounds
  memory, time and output, but it is not a sandbox. A legitimate document over a cap fails as
  `internal_error`; real SBCs are far below the caps (the Kaiser SBC prints well under 1 MB and
  5,000 lines). One more JVM of up to 256 MB can run beside the two upload children.
