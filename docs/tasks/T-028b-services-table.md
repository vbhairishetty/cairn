---
id: T-028b
title: Read the SBC services table into rows and columns
status: IN_PROGRESS
complexity: high
risk: high
agent: sde2-implementer
modules: [extract]
branch: feat/T-028b-services-table
depends_on: [T-028a]
design_refs: ["docs/designs/cairn.md#3-why-the-data-is-messy", "docs/adr/0007-raw-cell-storage-and-extractor-contract.md"]
threats: [TM-01, TM-08]
---

# T-028b: Read the SBC services table into rows and columns

## Goal

Inside the extraction child, emit the `services` section as one cell per table cell, so normalize
can map each row to a service and each network column to a typed rule. Success is measured
against the three hand-checked golden files.

## Context

- T-028a (as built): `ShapeCollector.collect` returns `Failed` on an operator PDFBox rejects (for
  example an extra `Q`) instead of PDFBox's log-and-continue, so such a page falls back to line
  cells; a `Do` naming a missing or non-form XObject is skipped. `TooMany` comes from its caps:
  20,000 subpaths, 200,000 points, 50,000 operators, 1,000 form draws per page. No fixture page does this. If real SBCs hit it often, a later card may
  relax it; this card does not.
- T-028a (as built): a clipping path that is also painted (`W f`, `W S`) emits no shape, and
  Type3 glyph outlines are never collected. The fixtures draw cell edges with plain `re f`.
- Today `cells()` in `TextExtractorMain` strips the whole document with one `writeText`, checks
  for scans, tags sections with `SectionLocator`, and emits one cell per visual line, rows
  numbered per page. A visual line mixes columns and one table cell spans several lines, so the
  reader works on text runs.
- `PDFTextStripper` calls `writeString(word, positions)` once per word, in x order, with
  `writeWordSeparator` between words and `writeLineSeparator` after each line.
- Orchestrator prototype (2026-12-05, Python over PDFBox 3.0.8 runs split at gaps above 6 pt and
  the rectangles T-028a collects; a guide, not code to port). With no hand-set positions and no
  label list: exactly 30 service rows per fixture (every row's service text a known SBC template
  label) and all 180 in- and out-of-network cells (30 rows x 2 networks x 3 fixtures) equal to the
  golden `source.text`. Steps and measured ranges:
  - Columns: left and right edges of shapes at least 10 pt tall in the services region, seen at
    least 3 times, merged within 8 pt into boundary clusters: exactly 6 boundaries (5 columns) on
    every services page. Same result for merge 6 to 12 pt and occurrences 3 to 6.
  - Cells per column: top and bottom edges of shapes that span the column from the middle of its
    left cluster to the middle of its right one, within a span tolerance (3 pt); edges within 1 pt
    merged; a cell is the gap between consecutive edges taller than 3 pt. Same result for span
    tolerance 1.5 to 4.5 pt; at 6 pt the per-line boxes (about 6 pt inside each cell) count and
    results break.
  - Jitter (10 seeds, each coordinate moved independently): text up to 2 pt, unchanged; shapes up
    to 0.5 pt, unchanged; shapes up to 1 pt, one Aetna cell lost in some draws.
  - Each page's table starts with a title row whose service cell reads "Services You May Need" (the
    heading `SectionLocator` matches); the network and limitations titles sit in the cells beside
    it. Every continuation page repeats it.
  - Text that continues from the previous page (Kaiser pages 3 and 4: limitations text and a
    medical-event fragment) sits in a drawn row whose service cell is empty, right after the
    title row. Service cells themselves never split across pages in the fixtures.
  - Multi-row cells outside the medical-event column (checked on the PDFs, 2026-12-16): none on
    Kaiser or Premera; Aetna page 4 has one limitations cell ("Cost sharing does not apply for
    preventive services ...") spanning three service rows. None in a network column.
  - Rejected rules: grouping lines by vertical gap (works only at exactly 6 pt); assigning each
    line to the nearest label (Aetna 45 of 60).

## Acceptance criteria

1. Given `TextLineStripper`, Then it also records, per page, `List<TextRun>` where
   `record TextRun(int line, String text, double x0, double y0, double x1, double y1)`: `line` is
   the index of the visual line (the same index the line cells use; runs of lines the stripper
   skips are dropped, and a run whose cleaned text is empty is dropped), a run is consecutive words of one
   line whose gap (last position of one word to the first of the next) is at most 6 pt, the
   separator at a split is dropped, text goes through `TextExtractorMain.clean`, and boxes come
   from positions only (clamped and rounded as line boxes). Lines are unchanged. The report states
   the fixtures' smallest gap between columns and largest gap inside a cell, and a test shows the
   fixture results hold with the split at 5 and 7 pt. The report goes in the PR description.
2. Given the child, Then `TextExtractorMain.run(Path, int, Function<PDPage, ShapeResult>)` stays
   the test seam (the child passes `ShapeCollector::collect`), and inside it the work is split
   into package-private steps: `Stripped strip(PDDocument)` returning
   `record Stripped(List<ExtractedCell> lines, Map<Integer, List<TextRun>> runsByPage)` (one
   `writeText` as today); then the scan check and `SectionLocator` as today; then, for each page
   with `SERVICES` lines, the injected function applied to `document.getPage(page - 1)` (pages
   in cells are 1-based) and
   `Optional<List<TableCell>> ServicesTableReader.read(List<TextRun> runs, List<PageShape> shapes,
   Tuning tuning)` with `runs` = the runs of that page's `SERVICES` lines. The services region is
   the y-range from the smallest `y0` to the largest `y1` of those runs; only shapes whose vertical
   middle lies inside it are used. `record Tuning(minShapeHeight, minEdgeCount, boundaryMerge,
   spanTolerance, edgeMerge, minCellHeight)` with `record Tuning(double minShapeHeight, int minEdgeCount, double boundaryMerge, double
   spanTolerance, double edgeMerge, double minCellHeight)`, `Tuning.DEFAULT` = (10, 3, 8, 3, 1, 3),
   lengths in points. The service column is column index 1. `TextRun` and `TableCell` use
   `double` coordinates and the existing `Bbox`.
3. Given the shapes, Then columns and cells are found as in Context. 5 columns (medical event,
   service, two networks, limitations) or 6 (three networks) are accepted. Each run belongs to the
   column containing its `x0` and to the cell containing its vertical middle. A cell's text is its
   runs ordered by (`line`, `x0`), joined with one space, whitespace collapsed.
4. Given the service column's cells top to bottom, Then: the first must be the title cell (text
   equal to "Services You May Need" after the section finder's normalization); its row holds every
   cell whose vertical middle lies within it (the column titles). Next may come one continuation
   row: a service cell with no text, holding the cells of other columns that overlap it. Every
   other service cell must have text and starts a service row. Each other column's cell joins the
   row whose service cell it overlaps most (ties: the upper row); a medical-event or limitations
   cell spanning several rows is emitted once, in its first row. Cells with no text are not emitted.
5. Given `record TableCell(int row, int col, String text, Bbox bbox)` (row relative to the table), Then
   `TextExtractorMain` numbers rows when it emits: per page, one counter from 0 in emission order
   (lines before the services lines, the table rows title first, then lines after), so (row, col)
   stays strictly increasing (T-028a); within a row, cells are emitted in `col` order. `col` is the
   column index; bbox is the union of the cell's
   runs. Runs of `SERVICES` lines outside the table box (union of all cells), such as a page
   footer, are emitted after the table as today (one cell per visual line, column 0).
6. Given any of: `TooMany`, `Rotated`, `Failed`; a column count other than 5 or 6; a first service
   cell that is not the title; an empty service cell anywhere but right after the title; a run in
   the table box but in no cell (for example in a gap of 3 pt or less between cells); two cells in
   one (row, col); a multi-row cell in a network or service column; more than 60 service rows; a
   cell over 2,000 code points (`CellValidator.MAX_TEXT_CHARACTERS`); or any exception in the
   reader, Then that page's services lines are emitted exactly as before this card, and nothing is
   logged. On both paths the multiset of words emitted equals the multiset of words in the page's
   services lines (tested).
7. Given the three fixtures, When a real child extracts them (the IT parses the child's real
   output), Then each has exactly 30 service rows, and its expectation file
   `src/test/resources/fixtures/sbc/<fixture>.services-table.json` holds:
   `{"fixture": "...", "network_columns": {"in_network": 2, "out_of_network": 3}, "rows": [{"page": 2,
   "service_text": "...", "services": ["primary_care"], "in_network": "...", "out_of_network": "...",
   "limitations": "..." (Kaiser only; Aetna and Premera repeat or merge notes across rows, so
   their limitations text is not asserted)}], "continuations": [{"page": 3, "col": 4,
   "text": "..."}]}`, in page and row order. The IT asserts every row in order, each network text
   also equal to the golden `source.text` for those `services`, and Kaiser's continuation cells on
   pages 3 and 4. The golden `limits_note` is not asserted. Each file validates against
   `src/test/resources/fixtures/sbc/services-table.schema.json` (Draft 2020-12,
   `additionalProperties: false`), checked by the IT before it uses the file. The implementer
   builds the files from the fixture PDFs; the orchestrator hand-checks it before it is trusted and records that in
   `SOURCES.md`.
8. Given the steps of criterion 2 called in-process on the three fixtures, Then criterion 7's
   network cells still hold when (a) shapes alone are jittered by up to 0.5 pt and (b) runs alone by
   up to 2 pt, each coordinate independently (fixed seed, 20 draws each), and (c) each `Tuning`
   field in turn is set to each end of its measured range (boundary merge 6 and 12, edge count 3 and
   6, span tolerance 1.5 and 4.5). The seed is a constant in the test; a failure at these bounds is
   reported to the orchestrator, never fixed by lowering the jitter. Like the fixture ITs, it fails
   rather than skips in CI when the fixtures are missing.
9. Given hostile input, Then a page with 20,000 shapes (the subpath cap, still accepted) and 5,000 runs is read in
   under 5 seconds
   in a unit test (sorting aside, work is linear); the reader throws nothing carrying text and logs
   nothing (TM-01, TM-08). The TM-01 row records the accepted risk that a crafted PDF can draw shapes
   that put text in the wrong column; normalize and the review screen still show the source cell.
10. Given `ChildOutputUnchangedIT`, Then it becomes the pin of this card's output:
    `child-output.sha256` is re-captured at the implementation commit (its header says so), and the
    IT, its Javadoc and the `TextExtractorMain` Javadoc ("result not used yet") are updated. The new
    hashes are trusted because criterion 7 checks the content. A new test runs each fixture through
    `run(file, 50, page -> new ShapeResult.TooMany())` and asserts the output equals the line
    output captured before this card (checked in as `child-output-lines.sha256`, the current
    `child-output.sha256` values), so fallback is proved byte for byte.
    `TextExtractorMainTest.shapesAreCollectedOnlyOnPagesWithServicesLines` stays;
    `noShapeResultChangesTheOutput` is replaced by per-result fallback tests. `ExtractKaiserIT`
    keeps its checks, including under 5,000 lines.

## Out of scope

- Mapping service texts and column titles to `Service` and `Network`, and joining continuation
  cells to the previous page's row (normalize).
- The Excluded Services and coverage-example tables (later cards). Vertical text.

## Files

| Action | Path | Purpose |
| --- | --- | --- |
| create | `src/main/java/app/cairn/extract/internal/ServicesTableReader.java`, `TextRun.java`, `TableCell.java`, `Tuning.java` | pure reader |
| modify | `src/main/java/app/cairn/extract/internal/TextLineStripper.java` | record runs |
| modify | `src/main/java/app/cairn/extract/internal/TextExtractorMain.java` | the steps of criterion 2; row numbering |
| modify | `docs/adr/0007-raw-cell-storage-and-extractor-contract.md`, `docs/threat-model.md` | extend the existing T-028b sentence: a services page is a table page when any services cell has `col` 1 or more, and the title row is the table's first row; accepted column risk |
| modify | `src/test/java/app/cairn/extract/internal/ChildOutputUnchangedIT.java`, `TextExtractorMainTest.java`, `src/test/resources/fixtures/sbc/child-output.sha256`; create `child-output-lines.sha256` | criterion 10 |
| create | `src/test/resources/fixtures/sbc/services-table.schema.json` | criterion 7 |
| create | `src/test/java/app/cairn/extract/internal/ServicesTableReaderTest.java`, `ServicesTableGoldenIT.java`, `ServicesTablePerturbationIT.java` | criteria 1 to 9 |
| create | `src/test/resources/fixtures/sbc/<fixture>.services-table.json` (three), `SOURCES.md` entry | criterion 7 |

## Public API

none (internal signatures in the criteria).

## Data

- None; `raw_cell.row_idx` and `col_idx` carry table positions for services cells.

## Tests required

| Test | Level | Covers criteria |
| --- | --- | --- |
| `ServicesTableReaderTest` (synthetic: wrapped labels, vertically centred cells, white cells with only borders, title row, continuation row, spanning medical-event cell, two and three networks, footer outside the table, two fonts on one line, every fallback trigger, word-multiset equality, 20,000 shapes) | unit | 1 to 6, 9 |
| `ServicesTableGoldenIT` (real child, three fixtures) | golden | 7 |
| `ServicesTablePerturbationIT` (in-process steps) | property | 1, 8 |
| `ChildOutputUnchangedIT`, the fallback byte test, `TextExtractorMainTest` | golden | 6, 10 |

## Security and privacy

- Trust boundaries touched: text and shapes of uploaded PDFs, inside the T-019 child.
- Threats: TM-01 (bounded, linear, failures fall back), TM-08 (no text in logs or errors);
  accepted risk in criterion 9.
- Personal data: none new.

## Gates

All gates in `/verify-gates` must pass.

## Definition of done

- [ ] Every acceptance criterion has a passing test
- [ ] Expectation files hand-checked by the orchestrator and recorded in `SOURCES.md`
- [ ] Gates pass, verified by the orchestrator
- [ ] Independent review: APPROVE
- [ ] Security review: PASS
- [ ] CI green on the pull request
- [ ] Director merged the pull request

## Decisions during implementation (orchestrator, 2026-12-16)

- Q1: on most pages a "What You Will Pay" heading is drawn as one rectangle across both network
  columns, above the network titles. In the title row only, cells of one column join top to
  bottom into one cell (text joined with one space, bbox the union). Two cells in one (row, col)
  stays a fallback trigger in every other row.
- Q2: PDFBox gives these fixtures whole chunks per `writeString`, not words. A word is a token with
  no whitespace (the `clean` notion of whitespace); characters map 1:1 to positions when the
  chunk's length equals its position count, otherwise the chunk is one word.
- Q3: "spans the column" means covering it: `x0 <= leftMid + tol` and `x1 >= rightMid - tol`, where
  a cluster's middle is (min + max) / 2.
- Q4: a medical-event or limitations cell that overlaps more than one service cell by more than
  `minCellHeight` goes in the first of them; otherwise in the row it overlaps most (ties: upper).
- Q5: the schema check in the IT is a small test-only checker for exactly the keywords the schema
  uses, failing on any other keyword, with its own rejection tests (no new dependency).
- D1: a shape is used when its y-range reaches into the services runs' y-range
  (`shape.y1 >= top && shape.y0 <= bottom`), not when its middle lies inside it; with the middle
  rule, 2 pt run jitter dropped the "What You Will Pay" rectangle on Kaiser pages 3 and 4.
- D2: a cell joins the continuation row only when it overlaps the empty service cell by more than
  `minCellHeight`; with any overlap, 0.5 pt shape jitter pulled the next row's cells into it.
- `ServicesTableReader.readTable` also returns the runs outside the table box, which the child
  prints after the table; `read` keeps the card's signature.
- Expectation files hand-checked by the orchestrator on 2026-12-16 against an independent reading
  of the PDFs (cell-rectangle prototype): 90 rows, every field equal; every network text equal to
  the golden `source.text`.

## Open questions

- none
