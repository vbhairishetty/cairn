# 0010. Extract exposes a document's cells to normalize

Status: Accepted
Date: 2026-12-16
Deciders: Director

## Context

`normalize` builds typed plan rules from the cells in `extract.raw_cell` (design section 5). The
dependency table lets `normalize` use `extract`, but `extract.RawCells` had only `deleteAll()`, and
`CellSection` was package-private in `extract.internal`. Data ownership says a module never reads
another module's tables, so `normalize` has no allowed way to read cells.

`CellsExtracted` is published inside the writer's transaction (ADR 0003), and the listener in
`normalize` runs before that transaction commits. It must see the cells that transaction wrote.

## Options considered

### `extract` exposes a read method and the types it returns (chosen)
- Pros: Data stays owned by `extract`. A plain call with a typed result. The transaction rule is
  one annotation.
- Cons: Adds two new public types (`RawCell`, `CellSection`) and one new method on `RawCells`.

### `normalize` reads `extract.raw_cell` directly
- Pros: No API change.
- Cons: Breaks data ownership and couples `normalize` to the table layout. Rejected.

### Put the cells in the `CellsExtracted` event
- Pros: No read call.
- Cons: Events carry IDs only (architecture.md), and a large cell list in an event copies document
  text through the event system. Rejected.

## Decision

Add these public types to the `extract` root package:

- `RawCells.forDocument(UUID documentId)`: the document's cells in (page, section, row, col)
  order, sections in the order of `CellSection`. An unknown document gives an empty list.
- `RawCell(id, page, section, row, col, text)`: one cell.
- `CellSection`: moved from `extract.internal`, same values and `code()`.

Transactions: `forDocument` uses `Propagation.REQUIRED`, so a call inside the writer's transaction
joins it and sees cells not yet committed. `deleteAll` stays `PROPAGATION_NEVER` on purpose: it
must not run inside a caller's snapshot (T-018).

Privacy: cell text is personal data. `forDocument` logs nothing, and `RawCell.toString` prints the
id, page, section, row and column, never the text. Callers follow the same rule (TM-08).

`normalize` also gets a small public `NormalizedPlans.deleteAll()` for "delete everything", and
its plan tables (migration `V202612171000`).

## Consequences

- `normalize` reads cells only through `RawCells`; the Modulith test keeps it off
  `extract.internal`.
- A later change to `raw_cell` columns changes `RawCell`, a public type, so it needs a new ADR or
  an update to this one.
- The delete-everything card must call `NormalizedPlans.deleteAll` with `RawCells.deleteAll`.
