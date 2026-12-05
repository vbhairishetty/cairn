---
id: T-027
title: Tag each extracted line with its SBC section and refuse documents that are not SBCs
status: IN_PROGRESS
complexity: high
risk: medium
agent: sde2-implementer
modules: [extract]
branch: feat/T-027-sbc-section-finder
depends_on: []
design_refs: ["docs/designs/cairn.md#3-why-the-data-is-messy", "docs/adr/0007-raw-cell-storage-and-extractor-contract.md"]
threats: [TM-01, TM-08]
---

# T-027: Tag each extracted line with its SBC section and refuse documents that are not SBCs

## Goal

Every cell the extraction child emits carries the SBC section it sits in (header, important
questions, services, excluded services, coverage examples, other), and a PDF that is not an SBC
is refused with `not_an_sbc`, so the table and normalize cards read only the right lines.

## Context

- T-018 and T-019 are merged. T-019's child (`TextExtractorMain`, `TextLineStripper` with
  `setSortByPosition(true)`) emits one cell per visual line with `section = "other"`, `col = 0`
  and page-wide `row` numbers. `ExtractorOutputParser` already accepts the six section values;
  `ExtractionResult.Refused(NOT_AN_SBC)` already exists and T-018's handler maps it (not retried).
  T-028 (the services table) consumes the sections.
- Design section 3: sections are found by headings, not page position; a document with fewer than
  2 of the 3 required headings ("Important Questions", "Common Medical Event", "Coverage
  Examples") fails with `not_an_sbc`.
- Because the child sorts by position, a visual line joins text from every column at that
  height. The services-table header is therefore printed differently in each fixture (sorted
  PDFBox text, checked by the orchestrator on 2026-12-04 with PDFBox 3.0.8, `setSortByPosition`):
  - Aetna: `Common Medical In-Network Out-of-Network Other Important`, then `Event Services You
    May Need Provider Provider Limitations, Exceptions, &`.
  - Kaiser: `Common Medical Limitations, Exceptions, & Other Important`, then `Services You May
    Need`, then `Event Network Provider Non-Network Provider Information`.
  - Premera: `Common  What You Will Pay`, then `ther Important`, then `Medical Event Services You
    May Need Network Provider ...`.
  - Every services page repeats the header. The phrase `Services You May Need` appears in all
    three, on every services page, and nowhere else.
- The coverage-example heading is `About these Coverage Examples:` in all three (Aetna's sorted
  text reads `A bout these Coverage Examples:`). The coverage examples fill the last SBC page; the
  pages after it (Aetna 8 to 10: accessibility and language notices; Premera 7: nondiscrimination
  notice) are notices.

## Public API

```java
// extract.internal (not public module API); pure, no PDFBox types
final class SectionLocator {
  record Line(int page, String text) {}                    // text already cleaned by the child
  record Result(List<CellSection> sections, boolean isSbc) {} // one section per input line, same order
  static Result locate(List<Line> lines);                  // never throws; empty input is not an SBC
}
```

The locator changes only `section`; it never renumbers rows or changes text, so rows stay
strictly increasing within a page and (page, section, row, col) stays unique.

## Acceptance criteria

1. Given the lines of a document in reading order, Then sections move forward only in this rank
   order: `header` < `important_questions` < `services` < `excluded_services` < notices
   (`other`) < `coverage_examples` < trailing `other`. A heading whose rank is lower than the
   current section is ignored. Every rule compares one normalized form: lower case with
   `Locale.ROOT` and all whitespace removed (so `A bout these` and `Important Quest ions` still
   match). Sections are assigned as follows:

   | Section | Starts at the first line that | Ends |
   | --- | --- | --- |
   | `header` | is the first line of the document | at the next heading |
   | `important_questions` | starts with `Important Questions` | at the next heading |
   | `services` | contains `servicesyoumayneed` or starts with `commonmedicalevent`; when this heading is accepted (its rank is not lower than the current section), the section starts at the nearest preceding line on the same page that starts with `common` (at most 3 lines back), and only lines tagged `header` or `important_questions` are retagged | at the next heading |
   | `excluded_services` | starts with `Excluded Services` or `Services Your Plan Generally Does NOT Cover` | at the next heading |
   | `other` (notices before the examples) | starts with `Your Rights to Continue Coverage`, `Contact Information for Your Rights`, `Your Grievance and Appeals Rights`, `Does this plan provide Minimum Essential Coverage`, or `Language Access Services` | at the next heading |
   | `coverage_examples` | starts with `aboutthesecoverageexamples` (no colon needed) | at the end of the last consecutive page, from the heading's page on, that contains `totalexamplecost` or `thisexampleeventincludes`, so examples that spill onto a second page stay in the section |
   | `other` | is on any page after the last coverage-examples page | end of document |

   A repeated services header on a
   later page stays in `services`, and a line inside a section that matches no heading keeps the
   current section (for example Premera's page 2 note "All copayment and coinsurance costs shown
   in this chart..." stays in `important_questions` until the services header).
2. Given heading matching, Then a phrase that is not at the line start (for the "starts with"
   rules) does not match: Kaiser page 1 `$0 See the Common Medical Events chart below for your
   costs` and Aetna page 7 `... these coverage examples are based on self-only coverage` do not
   start sections.
3. Given the 2-of-3 rule, Then the required headings are counted as distinct, each at most once,
   whenever their text rule matches, whatever the section rank: "Important Questions" (the
   `important_questions` rule), "Common Medical Event" (the `services` rule, detected through
   the `Services You May Need` column header printed beside it in every SBC, or the phrase
   itself at a line start), and "Coverage Examples" (the `coverage_examples` rule). Fewer than 2
   means not an SBC. Unit cases: exactly 2 (Important Questions and Coverage Examples, no
   services) is an SBC; exactly 1 is not; the same heading three times counts once.
4. Given the three fixture PDFs, When a real child extracts them, Then every line on the given
   page containing the text below gets the section shown ("contains", after the child's
   cleaning; parameterized; the test asserts all matching lines, and that at least one exists):

   | Fixture | Page | Line contains | Section |
   | --- | --- | --- | --- |
   | Kaiser | 1 | `City Of Seattle – Most Standard` | header |
   | Kaiser | 1 | `Important Questions Answers Why This Matters` | important_questions |
   | Kaiser | 2 | `Emergency room care` | services |
   | Kaiser | 4 | `Excluded Services & Other Covered Services` | excluded_services |
   | Kaiser | 5 | `Language Access Services` | other |
   | Kaiser | 6 | `Peg is Having a Baby` | coverage_examples |
   | Aetna | 1 | `THE CITY OF SEATTLE - MOST CITY` | header |
   | Aetna | 3 | `Emergency room care` | services |
   | Aetna | 5 | `Cosmetic surgery` | excluded_services |
   | Aetna | 7 | `Total Example Cost` | coverage_examples |
   | Aetna | 8 | `Assistive Technology` | other |
   | Premera | 3 | `Emergency room care` | services |
   | Premera | 5 | `Your Rights to Continue Coverage` | other |
   | Premera | 6 | `Managing Joe` | coverage_examples |
   | Premera | 7 | `Notice of availability and nondiscrimination` | other |

   Confirmed by the orchestrator on 2026-12-04 from a real child run (the T-019 child's JSON
   lines for each fixture) with these rules applied in a throwaway script: every row matches, and
   all three fixtures count 3 of 3 required headings.
5. Given a PDF with fewer than 2 required headings (a synthetic one-page brochure, built with
   PDFBox in the test, whose only heading line is `About these Coverage Examples:`), When it is
   extracted, Then the child prints the token `not_an_sbc` and no cells, and the job fails with
   `not_an_sbc`, not retried. A scanned page (fewer than 50 characters per page) is still
   `needs_ocr`: the `needs_ocr` check runs first.
6. Given the grammar, Then `not_an_sbc` is an accepted token (alone only):
   `ExtractorOutputParserTest`'s existing case that treats `not_an_sbc` as an unknown token
   changes to expect `Refused(NOT_AN_SBC)`; an unknown-token case stays with a different string
   (`not_a_token`), and `not_an_sbc` followed by a cell, or twice, is broken; the
   `TextExtractorMain` Javadoc lists four tokens; the T-019 addendum of ADR 0007 lists the token
   and the 2-of-3 rule; and design section 3's "Not an SBC" row says the "Common Medical Event"
   heading is detected through the `Services You May Need` column header.
7. Given the locator, Then its cost is linear in the number of lines: 20,000 lines are tagged
   under `assertTimeoutPreemptively(5 seconds)` in a unit test (a generous bound, not a
   performance target).

## Out of scope

- Table columns and rows, page stitching (T-028 and later). Vertical text boxes (T-019 review
  note) are for T-028.
- Normalizing cells into a plan.

## Files

| Action | Path | Purpose |
| --- | --- | --- |
| create | `src/main/java/app/cairn/extract/internal/SectionLocator.java` | pure section rules |
| modify | `src/main/java/app/cairn/extract/internal/TextExtractorMain.java` | apply the locator, print `not_an_sbc` |
| modify | `src/main/java/app/cairn/extract/internal/ExtractorOutputParser.java` | accept the token |
| modify | `docs/adr/0007-raw-cell-storage-and-extractor-contract.md` | T-019 addendum: token and rule |
| modify | `docs/designs/cairn.md` | section 3 "Not an SBC" row: how the heading is detected |
| create | `src/test/java/app/cairn/extract/internal/SectionLocatorTest.java` | rules and edge cases |
| modify | `src/test/java/app/cairn/extract/internal/ExtractorOutputParserTest.java`, `TextExtractorMainTest.java` | token |
| create | `src/test/java/app/cairn/extract/internal/ExtractSectionsIT.java` | the fixture table |

`IsolatedTextExtractor` needs no change: `ExtractorOutputParser.TOKENS` maps the token.

## Data

- No new tables; `raw_cell.section` now carries real values.

## Tests required

| Test | Level | Covers criteria |
| --- | --- | --- |
| `SectionLocatorTest`: each rule; the three real services-header layouts above; Kaiser page 4 with excluded services and a notice on one page; a heading repeated after a later section; a `Services You May Need` line on a notice page that must not retag earlier lines; coverage examples spilling onto a second page; split words (`A bout`, `Quest ions`); a phrase not at the line start; `&` and curly apostrophes; the 2-of-3 boundaries; empty input; one line; linear time | unit | 1, 2, 3, 7 |
| `ExtractSectionsIT` (three fixtures; fails, never skips, when a PDF is missing and `CI` is set; skips locally when the PDF is missing) | integration | 4 |
| `TextExtractorMainTest` (brochure; scanned brochure stays `needs_ocr`) | unit | 5 |
| `ExtractorOutputParserTest` (token) | unit | 6 |

## Security and privacy

- Trust boundaries touched: text extracted from documents, inside the T-019 child.
- Threats: TM-01 (linear work inside the child; the child's deadline tests stay green), TM-08 (no
  text in logs or errors).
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

## Notes

- Readiness review of 2026-12-04 (T-027-1 to T-027-14) shaped this card.
- "Common Medical Event" in the design's 2-of-3 rule is detected through the `Services You May
  Need` column header, because position-sorted extraction splits and interleaves the heading
  differently in every fixture.
