---
id: T-028a
title: Collect table shapes in the extraction child and allow table cells in the output
status: IN_PROGRESS
complexity: medium
risk: high
agent: sde2-implementer
modules: [extract]
branch: feat/T-028a-table-shapes
depends_on: []
design_refs: ["docs/adr/0007-raw-cell-storage-and-extractor-contract.md", "docs/designs/cairn.md#3-why-the-data-is-messy"]
threats: [TM-01, TM-08]
---

# T-028a: Collect table shapes in the extraction child and allow table cells in the output

## Goal

Give the extraction child what the services-table reader (T-028b) needs, with no change to
today's output: (1) the painted rectangles of a page, collected safely by a non-rendering engine,
and (2) an output contract that accepts several cells in one row.

## Context

- Director decision 1a (2026-12-02): no Tabula; read tables from PDFBox 3 text positions and
  ruling shapes from a non-rendering `PDFGraphicsStreamEngine`.
- The three fixture SBCs draw every services-table cell as a filled rectangle, with thin filled
  strips as borders and smaller boxes behind each text line (orchestrator probe, 2026-12-05).
- `ExtractorOutputParser.parse` rejects a cell whose `row` is not greater than the previous
  cell's row on the same page, so two cells in one row fail the whole job today. `CellValidator`
  checks positions are unique and in range; it has no ordering rule.
- `ChildDoesNotRenderTest` allows exactly one stream engine (`TextLineStripper`);
  `ImageStreamNotDecodedTest` proves image placements are never decoded.
- `TextExtractorMain` maps any `RuntimeException` while reading to `UNREADABLE` (exit 5).
- `TextLineStripper.fit` clamps a coordinate to the displayed crop box and rounds to 2 decimals.

## Acceptance criteria

1. Given the output parser, Then cells on a page must have strictly increasing (row, col) in
   lexicographic order (row first); several cells may share a row with increasing `col`. Rows stay
   numbered per page across all sections (as today). A repeated (row, col) or a step backwards
   fails with `ExtractionFailedException`. The parser's `seen` set stays (it also guards section).
   `CellValidator` is unchanged. ADR 0007 is edited at: the "uses only `PDFTextStripper` through
   one subclass" sentence (now two named engines), "one per visual line, with column 0 for now"
   (services cells may be table cells from T-028b), and "row increasing within a page" (now
   "(row, col) increasing within a page").
2. Given `ShapeResult ShapeCollector.collect(PDPage page)`, Then it returns one of
   `ShapeResult.Shapes(List<PageShape> shapes)`, `ShapeResult.TooMany()`, `ShapeResult.Rotated()`
   or `ShapeResult.Failed()`. `record PageShape(float x0, float y0, float x1, float y1)` is the
   bounding box of one filled or stroked subpath: each `re` is its own subpath, and each
   `moveTo` starts a new one. `endPath` (as after `W n`) and `clip` discard the current path and
   emit nothing. Curves are boxed by their control points, never flattened. Coordinates: for
   rotation 0, `x' = x - crop.llx` and `y' = crop.ury - y`, then each is clamped to the crop box
   and rounded to 2 decimals as `TextLineStripper.fit` does; any non-zero `/Rotate` returns
   `Rotated`; a subpath with a non-finite coordinate is skipped and counts toward the caps.
   `drawImage`, `shadingFill` and every other callback do nothing and never touch the image or
   shading object.
3. Given hostile pages, Then the collector stops with `TooMany` when a page exceeds 20,000
   subpaths, 200,000 path points, or 50,000 operators processed (counted in `processOperator`, so
   form XObjects that call each other many times are bounded too). Stopping uses a private
   unchecked exception thrown from a callback and caught inside `collect`; any other exception
   from PDFBox is caught there and returns `Failed`. Nothing is logged, and no exception or result
   carries document text.
4. Given `TextExtractorMain`, Then it calls `collect` per page only for pages that have services
   lines, keeps that page's shapes only while that page is processed, and on `TooMany`, `Rotated`
   or `Failed` changes nothing (in this card the shapes are always unused).
5. Given `ChildDoesNotRenderTest`, Then `ShapeCollector` is added to `ALLOWED_STREAM_ENGINES`; the
   stream-engine assertion becomes `containsExactlyInAnyOrder(TextLineStripper, ShapeCollector)`;
   a new assertion checks `ShapeCollector`'s superclass is `PDFGraphicsStreamEngine`. The existing
   class-wide rule that nothing in the child's closure calls `getImage` or a decoder already covers
   `drawImage`; the card relies on it and adds no method-scoped rule.
6. Given `ImageStreamNotDecodedTest`'s image placements (Flate, inline, form, Type3, soft mask,
   tiling pattern, JPX, JBIG2, DCT), Then each is also run through `ShapeCollector` and is not
   decoded. `ShapeCollectorTest` covers: 20,000 thin rectangles (shapes) and 20,001 (`TooMany`);
   one path of 200,001 `lineTo` calls (`TooMany`); a form called by itself through several children
   (`TooMany` by operator count, under 1 second); a non-zero crop-box origin; `/Rotate 180`
   (`Rotated`); a NaN coordinate (skipped); `re re re f` (three shapes); `W n` (no shape).
7. Given the three fixtures, When the child runs, Then its output is byte-for-byte equal to the
   output captured at the parent commit: the implementer captures it first (child stdout for each
   fixture), checks the SHA-256 of each into `src/test/resources/fixtures/sbc/child-output.sha256`,
   and an IT compares (fails, never skips, in CI, like `ExtractKaiserIT`). The largest fixture's
   extraction time before and after is stated in the report.
8. Given `docs/threat-model.md`, Then the TM-01 row's defense column adds "the shape collector
   (T-028a) collects rectangles only, with subpath, point and operator caps, and never decodes
   images" and its test column adds `ShapeCollectorTest` and the extended
   `ImageStreamNotDecodedTest`.

## Out of scope

- Reading the table (T-028b).

## Files

| Action | Path | Purpose |
| --- | --- | --- |
| create | `src/main/java/app/cairn/extract/internal/ShapeCollector.java`, `PageShape.java`, `ShapeResult.java` | shape collection |
| modify | `src/main/java/app/cairn/extract/internal/TextExtractorMain.java` | call the collector (output unused) |
| modify | `src/main/java/app/cairn/extract/internal/ExtractorOutputParser.java` | (row, col) rule |
| modify | `docs/adr/0007-raw-cell-storage-and-extractor-contract.md`, `docs/threat-model.md` | criteria 1, 8 |
| create | `src/test/java/app/cairn/extract/internal/ShapeCollectorTest.java`, `ChildOutputUnchangedIT.java`, `src/test/resources/fixtures/sbc/child-output.sha256` | criteria 2, 3, 6, 7 |
| modify | `ExtractorOutputParserTest`, `ChildDoesNotRenderTest`, `ImageStreamNotDecodedTest` | criteria 1, 5, 6 |

## Public API

none.

## Data

- None (`raw_cell` unchanged).

## Tests required

| Test | Level | Covers criteria |
| --- | --- | --- |
| `ExtractorOutputParserTest` (same row, increasing col accepted; repeat and backwards rejected) | unit | 1 |
| `ShapeCollectorTest` | unit | 2, 3, 6 |
| `ChildDoesNotRenderTest`, `ImageStreamNotDecodedTest` | architecture, security | 5, 6 |
| `ChildOutputUnchangedIT` | golden | 4, 7 |

## Security and privacy

- Trust boundaries touched: vector content of uploaded PDFs, inside the T-019 child.
- Threats: TM-01 (bounded work, no image or shading decoding, a second engine proved like the
  first, failures fall back), TM-08 (no text in logs or errors).
- Personal data: none new.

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
