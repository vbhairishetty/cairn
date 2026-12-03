# 0007. Store raw cells as one set per document behind an extractor contract

Status: Proposed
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
- Follow-ups: T-019 replaces `UnavailableCellExtractor`. The delete-everything card calls
  `RawCells.deleteAll()` after committing the document deletions. The normalize card adds a
  read method to `RawCells`.
