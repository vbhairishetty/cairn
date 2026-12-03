---
id: T-019
title: Extract text lines from PDFs in an isolated child process
status: IN_PROGRESS
complexity: high
risk: high
agent: sde2-implementer
modules: [extract]
branch: security/T-019-isolated-text-extractor
depends_on: [T-018, T-020]
design_refs: ["docs/designs/cairn.md#3-why-the-data-is-messy", "docs/designs/cairn.md#4-architecture", ".claude/rules/security.md#injection"]
threats: [TM-01, TM-08]
---

# T-019: Extract text lines from PDFs in an isolated child process

## Goal

Implement T-018's `CellExtractor` so PDFBox opens the document only in a separate, heap-capped,
time-limited Java process, never in the application, and its output is a bounded, strictly
validated list of text-line cells. Table and section reading build on this later.

## Context

- The upload check already does this for page counting: `documents.internal.IsolatedPageCounter`
  and `PdfInspectorMain` (TM-01). `extract` may not use `documents.internal`, so this card writes
  its own launcher on the same pattern; two similar launchers are acceptable (rule of three).
  Reuse the counter's JVM flags and its nested-jar branch (`PropertiesLauncher` with
  `-Dloader.main=` when the app runs from the executable jar).
- T-018 defines `CellExtractor.extract(UUID documentId, InputStream pdf)` (the caller closes the
  stream), `ExtractionResult` (`Cells` or `Refused` with one of six codes), `ExtractedCell`,
  `CellSection`, `Bbox(double x0, y0, x1, y1)`, the handler-side cell validation, and the
  placeholder `UnavailableCellExtractor`, which this card deletes with its test.
- Director, 2026-12-02: `.claude/rules/security.md` says the extraction child follows the
  inspector's rules except that its stdout carries cell text as JSON lines, capped in size and
  count, validated field by field, stored only in `raw_cell` and never logged. Out of memory is
  `decompression_limit`. JBIG2 and JPX images are never decoded (2026-12-01).
- The classpath has PDFBox 3.0.8 and no JBIG2 or JPX decoder plugin.
- `cairn.jobs.handler-timeout` defaults to 5 minutes. The worker interrupts a handler at that
  limit; this extractor enforces its own, shorter limit itself.
- T-020 is a dependency because criterion 10 needs the Kaiser PDF fetched in CI.

## Child output grammar

The child prints exactly one of:

- one token line, alone: `needs_ocr`, `encrypted_pdf` or `too_many_pages`, then exits 0;
- 1 to 20,000 JSON lines, then exits 0.

Each JSON line is an object with exactly these keys, in any order:
`{"page":1,"section":"other","row":0,"col":0,"text":"...","bbox":[x0,y0,x1,y1]}`.

| Exit | Meaning | Result |
| --- | --- | --- |
| 0 | output per the grammar | `Cells` or `Refused` for the token |
| 3 | out of memory (`-XX:+ExitOnOutOfMemoryError`) | `Refused(DECOMPRESSION_LIMIT)` |
| 4 | the child's own deadline (only when the parent is gone) | `Refused(PARSE_TIMEOUT)` |
| - | the parent's `waitFor(parseTimeout)` expires (the normal timeout) | `Refused(PARSE_TIMEOUT)` |
| - | output cap exceeded, or the reader thread failed | `ExtractionFailedException` |
| 5 | PDFBox could not read the file | `ExtractionFailedException` (`internal_error`, retried; the attempt cap ends it) |
| other, or killed | unknown | `ExtractionFailedException` |

`ExtractionFailedException` has a fixed message, no cause and no suppressed exceptions. It is the
only exception `IsolatedTextExtractor` throws; on interrupt it restores the thread's interrupt
flag first. The extractor never returns `not_an_sbc` in this card.

## Acceptance criteria

1. Given the child (`TextExtractorMain`), When it reads a PDF, Then it uses `PDFTextStripper`
   with `setSortByPosition(true)` and emits one cell per non-blank visual line: `section`
   `"other"`, `col` 0, `row` counting from 0 per page, `text` with C0 and C1 control characters
   replaced by a space, runs of whitespace (including no-break spaces) collapsed to one space,
   and trimmed. `bbox` is in the page as displayed (after `/Rotate`), in PDF points, with the
   origin at the top-left of the displayed crop box and y growing downward: over the line's
   `TextPosition`s, x0 = min `getXDirAdj()`, x1 = max (`getXDirAdj()` + `getWidthDirAdj()`),
   y0 = min (`getYDirAdj()` - `getHeightDir()`), y1 = max `getYDirAdj()`, rounded to 2 decimals
   and clamped to the displayed crop box; text outside it is kept with its clamped box. Worked
   example: on a 612 x 792 page with `/Rotate 90`, a line drawn at the top-left of the displayed
   page has x0 and y0 near 0, and x1 is at most 792. A line over 2,000
   characters fails the child (exit 5); real SBC lines are far shorter. Synthetic test PDFs
   give exact expected text and boxes within 0.5 points, including a page rotated 90 degrees
   and a crop box not at (0, 0).
2. Given the compiled classes of `TextExtractorMain` and every `extract.internal` class it uses,
   When `ChildDoesNotRenderTest` scans them (an ArchUnit rule), Then the only stream engines are `PDFTextStripper` and one
   named subclass of it in `extract.internal`, and nothing references
   `org.apache.pdfbox.rendering`, `PDFRenderer`, `PageDrawer`, `PDImageXObject`, `getImage`,
   `getOpaqueImage`, `javax.imageio`, or any other direct subclass of `PDFStreamEngine`; and a dependency check fails the build if a JBIG2 or JPX plugin
   (for example `jbig2-imageio`, `jai-imageio-jpeg2000`) appears on the classpath.
3. Given a synthetic PDF with one text line and a Flate-compressed image XObject of
   20,000 x 20,000 RGB pixels (about 1.2 GB decoded, a few kilobytes compressed), When a real
   child with `-Xmx64m` extracts it, Then it exits 0 with the text line. In the same test class,
   a test-only main that calls `getImage` on that PDF under `-Xmx64m` exits 3, which proves the
   PDF would exhaust the heap if decoded.
4. Given the launcher, When it starts the child, Then the command holds only fixed values: the
   `java` under `java.home`, `-Xmx` from `cairn.extract.max-heap`, `-XX:+ExitOnOutOfMemoryError`,
   `-XX:+DisplayVMOutputToStderr`, `-XX:+UseSerialGC`, `-XX:TieredStopAtLevel=1`,
   `-Djava.awt.headless=true`, the app's classpath with every entry made absolute against the
   parent's working directory (under `java -jar cairn.jar` the property is the relative
   `cairn.jar`), the fixed main class (directly, or through
   `PropertiesLauncher` with `-Dloader.main=` in the executable jar), then the temporary file
   path, the page limit (`cairn.documents.max-pages`, 50) and the time limit in milliseconds.
   The working directory is the `extract` folder (so no `loader.properties` from elsewhere is
   read), the environment is exactly `LANG=C.UTF-8`, stdin is closed, stderr is discarded, and
   the child silences PDFBox and all logging as `PdfInspectorMain` does. A package-private,
   test-only constructor takes the main class, so tests can start scripted children; nothing
   in configuration reaches it.
5. Given a document, When it is extracted, Then up to 10 MB + 1 byte is copied from the stream
   to `extract-<uuid>.part`, created with `CREATE_NEW` and owner-only permissions, directly in
   the owner-only `extract` folder under the data directory; more than 10 MB fails. The launcher
   refuses any other path. A data directory that cannot hold owner-only files fails at startup
   with a fixed message.
6. Given the child is running, Then the extractor itself waits with `waitFor(parseTimeout)`
   while a named reader thread reads stdout. The reader stops at `cairn.extract.max-output` + 1
   byte, catches every `Throwable` and records only a fixed failure flag (no message). On the
   time limit, on the cap, or on a reader failure, the extractor kills the child and waits for
   it to exit (as `IsolatedPageCounter.stop` does). In a `finally`, in this order: kill and wait,
   close and join the reader, delete the temporary file. Precedence: timeout, then exit 3 and 4,
   then cap exceeded, then contract failure.
7. Given the child's stdout, When the parser reads it, Then it decodes UTF-8 with a
   `CharsetDecoder` set to `REPORT`, caps each line at 16 KB, and parses each line with Jackson
   configured with `STRICT_DUPLICATE_DETECTION`, `FAIL_ON_TRAILING_TOKENS`, no scalar coercion,
   `StreamReadConstraints` (string length 8,000 bytes, nesting depth 2), and
   `INCLUDE_SOURCE_IN_LOCATION` off. It accepts a line only if: the keys are exactly the six
   above; `page` is an integer from 1 to the page limit given to the child (the output does not state the page count; corrected by the orchestrator on 2026-12-03) and never decreases; `section` is one of the six
   values; `row` is an integer 0..9,999 and increases within a page; `col` is an integer 0..99;
   (page, section, row, col) is unique; `text` is 1..2,000 characters, has no C0 or C1 control
   characters, and is already collapsed and trimmed; `bbox` is 4 finite numbers in 0..10,000.
   A token line is accepted only alone. Output is used only with exit 0.
8. Given output that breaks the grammar or any rule above, Then the extractor throws
   `ExtractionFailedException` (`internal_error`, retried by the worker); a legitimate document
   over the caps gets the same result, which is accepted because real SBCs are far below them
   (criterion 10).
9. Given a PDF whose emitted cell text, after collapsing, totals fewer than 50 characters times
   its page count, Then the child prints `needs_ocr` and no cells. The check runs before any
   output is written, so the child buffers its cells first. Encrypted PDFs print
   `encrypted_pdf`; more pages than the page-limit argument print `too_many_pages`.
10. Given the Kaiser fixture, When the worker runs a real extraction job (T-018 handler, this
    extractor), Then the job is `done`, every page 1 to 6 has rows, page 2 has a row whose text
    contains `Emergency room care` (the golden file's `er_facility` source page), and the output
    is under 1 MB and 5,000 lines. The test fails, never skips, when the PDF is missing and `CI`
    is set.
11. Given configuration, Then `cairn.extract` is a validated record:

    | Key | Default | Rule |
    | --- | --- | --- |
    | `work-dir` | `${cairn.documents.data-dir}/extract` | must be creatable owner-only |
    | `max-heap` | 256MB | at least 64MB |
    | `max-output` | 4MB | 1MB to 16MB |
    | `parse-timeout` | 30s | 1s to 2m (chosen so the copy, the child, the drain and the kill wait finish well inside the 5-minute handler timeout) |

12. Given startup, Then `ExtractWorkFolderCleaner` runs before the job worker starts and deletes
    leftover regular files named `extract-*.part` in the folder only (no recursion, no links
    followed). `data-and-privacy.md` notes that such a file can outlive a killed application
    until the next start, and the delete-everything card must clear the folder (TASKS.md).
13. Given every failure path (start failure, copy failure, timeout, cap, contract failure,
    interrupt) with poisoned cell text in the child's output, Then neither the text nor the
    temporary file name appears in logs, exception messages, causes or suppressed exceptions.
14. Given the application, Then `getBeansOfType(CellExtractor.class)` has exactly one entry
    (this one), the placeholder and its test are gone, and an upload's extraction job now runs
    the child.
15. Given `docs/adr/0007-raw-cell-storage-and-extractor-contract.md` (T-018) and
    `docs/threat-model.md`, Then the ADR records the child, the grammar, the caps, and the
    residual risk: the child runs as the same user and can read the data directory, so it bounds
    resources but is not a sandbox; TM-01 describes the extraction child with this card's test
    names.
16. Given `LogPrivacyScan`, Then its forbidden-value set is built from every
    `src/test/resources/fixtures/sbc/*.golden.json` (not only Kaiser), fails if any file yields
    no values, and names values by file and index only; `LogPrivacyScanTest` asserts each golden
    file contributes at least one value and that a Premera `source.text` is flagged. (T-021
    security S1, added by the director on 2026-12-03.)

## Out of scope

- Sections, table columns and page stitching (later cards).
- A shared launcher with `documents` (rule of three).
- An unreadable-PDF error code; exit 5 is retried as `internal_error` for now.

## Files

| Action | Path | Purpose |
| --- | --- | --- |
| create | `src/main/java/app/cairn/extract/internal/TextExtractorMain.java` | child main |
| create | `src/main/java/app/cairn/extract/internal/IsolatedTextExtractor.java` | `CellExtractor`: copy, launch, wait, kill, clean up |
| create | `src/main/java/app/cairn/extract/internal/ExtractorOutputParser.java` | the grammar, pure |
| create | `src/main/java/app/cairn/extract/internal/ExtractionFailedException.java` | the one failure exception |
| create | `src/main/java/app/cairn/extract/internal/ExtractProperties.java` | criterion 11 |
| create | `src/main/java/app/cairn/extract/internal/ExtractWorkFolderCleaner.java` | criterion 12 |
| delete | `src/main/java/app/cairn/extract/internal/UnavailableCellExtractor.java` and its test | T-018 placeholder |
| modify | `src/main/resources/application.yml`, `docs/adr/0007-...`, `docs/threat-model.md`, `.claude/rules/data-and-privacy.md` | |
| create | tests listed below, plus the test-only image-decoding main | |

## Public API

none (implements T-018's `CellExtractor`).

## Data

- None.

## Tests required

| Test | Level | Covers criteria |
| --- | --- | --- |
| `TextExtractorMainTest` (synthetic PDFs: text, boxes, rotation, crop box, control characters, long line, needs_ocr at 49 and 50 average, a blank page among text pages, encrypted, too many pages) | unit | 1, 9 |
| `ChildDoesNotRenderTest`, classpath plugin check | architecture | 2 |
| `ImageStreamNotDecodedTest` (real child; negative control exits 3) | security | 3 |
| `IsolatedTextExtractorTest` (each row of the exit table, command in both modes, working directory, environment, stderr, temp file rules, timeouts, each exit code, cap, 3 MB output without deadlock, killed parent through a helper JVM, cleanup order) | unit and process | 4, 5, 6, 8 |
| `ExtractorOutputParserTest` (parameterized over every rule in criterion 7) | unit | 7, 8 |
| `ExtractorLogPrivacyTest` (each failure path with poisoned text) | security | 13 |
| `ExtractKaiserIT` | integration | 10, 14 |
| `PackagedJarExtractionIT` (Failsafe: starts the repackaged jar with a relative `-jar` path from its own folder, which starts the child through `PropertiesLauncher` on a synthetic PDF) | integration | 4 |
| `ExtractPropertiesTest`, `ExtractWorkFolderCleanerTest` | unit | 11, 12 |
| `LogPrivacyScanTest` (every golden file in the scanned set) | security | 16 |

## Security and privacy

- Trust boundaries touched: uploaded files, text extracted from them, a child process.
- Threats: TM-01 (memory, CPU and time bounded in the child; fixed command; empty environment;
  no image decoding, proven by a real-child test with a negative control), TM-08 (no cell text
  or file names in logs, errors, causes or suppressed exceptions).
- Personal data: cell text travels from the child to `raw_cell` only; the temporary copy is
  deleted on every path and at startup.

## Gates

All gates in `/verify-gates` must pass (Spotless, Error Prone, unit and integration tests,
including `PackagedJarExtractionIT`, Modulith verify, JaCoCo 70% overall).

## Definition of done

- [ ] Every acceptance criterion has a passing test
- [ ] Gates pass, verified by the orchestrator
- [ ] Independent review: APPROVE
- [ ] Security review: PASS
- [ ] CI green on the pull request
- [ ] Director merged the pull request

## Open questions

- none

## Notes

- Live children: at most 2 upload children (`cairn.documents.max-live-parses`) plus this one,
  plus one more while a timed-out call is being killed. The Docker card sizes for four.
- Readiness reviews of 2026-12-02 shaped this card (first draft D4 to D6, D11 to D14; second
  draft D1 to D18).
