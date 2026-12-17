---
id: T-034a
title: Expose extracted cells to normalize and create the normalize plan tables
status: IN_PROGRESS
complexity: medium
risk: medium
agent: sde1-implementer
modules: [extract, normalize]
branch: feat/T-034a-normalize-schema
depends_on: [T-028b]
design_refs: ["docs/designs/cairn.md#5-data-model", "docs/designs/cairn.md#4-architecture", "docs/adr/0003-extract-implements-job-handler.md"]
threats: [TM-08]
---

# T-034a: Expose extracted cells to normalize and create the normalize plan tables

## Goal

Lay the ground for normalization (T-034b) with no behavior change to extraction: a read API for a
document's raw cells, the `normalize` schema with its plan tables, and a delete-all API for those
tables.

## Context

- `extract.RawCells` has only `deleteAll()`. `extract.internal.CellSection` is a package-private enum
  with `code()` used for the `raw_cell.section` check. Cells are written by `RawCellWriter.replace`
  in a `READ_COMMITTED` transaction that publishes `CellsExtracted` before commit (ADR 0003).
- `application.yml` lists `spring.flyway.schemas` and `locations` per module; existing migration
  versions are 12-digit timestamps (`V202612021000`).
- Director decisions (2026-12-16): 1a, a `plan_not_printed` table; 2a, a services page whose network
  columns are ambiguous gives no rules and a plan-level issue that validate turns into a review item
  with target `plan` and reason `ambiguous_network_columns`; the plan cannot be compared until it is
  resolved (a later manual-entry card gives the way to resolve it).
- architecture.md: a public API change gets an ADR.

## Public API

```java
// extract (root)
public interface RawCells {
  void deleteAll();
  /** The document's cells in (page, section, row, col) order; joins the caller's transaction. */
  List<RawCell> forDocument(UUID documentId);
}
/** One extracted cell. toString prints the id, page, section, row and col, never the text. */
public record RawCell(UUID id, int page, CellSection section, int row, int col, String text) {}
public enum CellSection { HEADER, IMPORTANT_QUESTIONS, SERVICES, EXCLUDED_SERVICES, COVERAGE_EXAMPLES, OTHER;
  public String code(); }   // moved from extract.internal, same codes

// normalize (root)
public interface NormalizedPlans {
  /** Deletes every normalized plan row, for "delete everything". */
  void deleteAll();
}
```

## Acceptance criteria

1. Given `extract.internal.CellSection`, Then it moves to the `extract` root as public `CellSection`
   with the same values and `code()`; every internal use is updated; no copy remains.
2. Given `RawCells.forDocument`, Then it returns the document's cells ordered by page, section ordinal,
   row, col, with ids; it uses `Propagation.REQUIRED`, so inside the writer's transaction it sees cells
   not yet committed (tested: `RawCellsReadIT` reads inside a transaction that wrote the cells); an
   unknown document gives an empty list; it logs nothing and its records print no cell text. Its
   Javadoc notes that `deleteAll` is deliberately `PROPAGATION_NEVER` and `forDocument` `REQUIRED`.
3. Given migration `src/main/resources/db/migration/normalize/V202612171000__normalize_create_plan_tables.sql`
   and `application.yml` listing schema `normalize` and location `classpath:db/migration/normalize`,
   Then the `normalize` schema holds:
   - `plan`: `id uuid pk`, `document_id uuid null unique`, `kind text not null` check (medical, dental,
     vision), `insurer`, `name` text null, `plan_type text null` check (HMO, PPO, EPO, POS, HDHP),
     `plan_year int null`, `coverage_start date null`, `coverage_end date null`,
     `premium_per_paycheck numeric(12,2) null`, `paychecks_per_year smallint null` check (12, 24, 26,
     52), `employer_hsa_contribution numeric(12,2) not null default 0`,
     `copays_exempt_from_deductible boolean not null default false`, `copay_exemption_cell_id uuid
     null`, check (the cell id is null when not exempt);
   - `cost_rule`: `id uuid pk`, `plan_id uuid not null references plan on delete cascade`, `service
     text not null` check (the 36 plan-format services), `network text not null` check (in_network,
     preferred, out_of_network), `type text not null` check (copay, coinsurance,
     copay_plus_coinsurance, free, not_covered, unparsed), `copay numeric(12,2) null`,
     `coinsurance_rate numeric(5,4) null`, `deductible_applies boolean null`, `limits_note text null`,
     `limits_note_cell_id uuid null`, `unparsed_reason text null` check (the `UnparsedReason` codes),
     `source_cell_id uuid null`, `confidence numeric(3,2) not null` check (0 to 1), `status text not
     null default 'extracted'` check (extracted, user_confirmed, user_corrected, user_entered), unique
     (`plan_id`, `service`, `network`);
   - `plan_not_printed`: `plan_id uuid references plan on delete cascade`, `service text` check (the
     services), `source_cell_id uuid not null`, primary key (`plan_id`, `service`);
   - `plan_issue`: `id uuid pk`, `plan_id uuid not null references plan on delete cascade`,
     `reason_code text not null` check (ambiguous_network_columns, duplicate_service_row,
     unmapped_service_row, services_page_not_read), `page int not null`, unique (`plan_id`,
     `reason_code`, `page`).
   A migration IT checks each check, unique key and cascade.
4. Given `NormalizedPlans.deleteAll`, Then it deletes every `plan` row (cascading to the others) and
   is tested; TASKS.md notes that the delete-everything card must call it with `RawCells.deleteAll`.
5. Given ADR 0010 ("extract exposes a document's cells to normalize"), Then it records the new public
   types, why normalize reads cells through the API (data ownership), the transaction rule, and that
   cell text never leaves through logs or `toString`.
6. Given design section 5, Then the `normalize` table lists the new columns and tables as in
   criterion 3, `cost_rule` adds `limits_note_cell_id` and `unparsed_reason`, and `review_item` gains
   target kind `plan` and reason `ambiguous_network_columns` with the sentence: "A services page whose
   network columns are missing, duplicated or ambiguous gives no rules and a review item on the plan;
   the plan cannot be compared until it is resolved, for example by entering the values by hand."
   (director 2a). The independent reviewer checks the text against this card.

## Out of scope

- Filling the tables (T-034b); limits and header (T-035); coverage examples (T-036); review items
  (T-037); wiring delete-everything (its own card).

## Files

| Action | Path | Purpose |
| --- | --- | --- |
| move | `extract/internal/CellSection.java` to `extract/CellSection.java` | criterion 1 |
| modify | `extract/RawCells.java`, `extract/internal/DefaultRawCells.java` and `CellSection` users | criteria 1, 2 |
| create | `extract/RawCell.java` | criterion 2 |
| create | `src/main/resources/db/migration/normalize/V202612171000__normalize_create_plan_tables.sql` | criterion 3 |
| modify | `src/main/resources/application.yml` | criterion 3 |
| create | `normalize/NormalizedPlans.java`, `normalize/internal/JdbcNormalizedPlans.java` | criterion 4 |
| create | `docs/adr/0010-extract-exposes-cells-to-normalize.md` | criterion 5 |
| modify | `docs/designs/cairn.md` (section 5), `TASKS.md` | criteria 4, 6 |
| create | `RawCellsReadIT`, `NormalizeSchemaIT`, `NormalizedPlansDeleteIT` | tests |

## Data

- New `normalize` tables owned by `normalize`; no change to `raw_cell`.

## Tests required

| Test | Level | Covers criteria |
| --- | --- | --- |
| `RawCellsReadIT` (order, read-your-writes in the writer's transaction, unknown document, toString) | integration | 1, 2 |
| `NormalizeSchemaIT` (each check, unique key and cascade) | integration | 3 |
| `NormalizedPlansDeleteIT` | integration | 4 |
| `ChildOutputUnchangedIT` (the `CellSection` move must leave child output byte for byte unchanged) | golden | 1 |
| `ModularityTest` (normalize uses only common and extract) | architecture | 1, 2 |

## Security and privacy

- Trust boundaries touched: none new (cell text already stored).
- Threats: TM-08 (no cell text in logs or `toString`).
- Personal data: `raw_cell` text is personal data; it is read in-process only.

## Gates

All gates in `/verify-gates` must pass.

## Definition of done

- [ ] Every acceptance criterion has a passing test or the named review check
- [ ] Gates pass, verified by the orchestrator
- [ ] Independent review: APPROVE
- [ ] Security review: PASS
- [ ] CI green on the pull request
- [ ] Director merged the pull request

## Open questions

- none (decisions 1a and 2a and the section 5 wording are approved)
