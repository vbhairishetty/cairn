---
id: T-026
title: Parse cost-sharing cell text into typed rules
status: IN_PROGRESS
complexity: high
risk: high
agent: sde2-implementer
modules: [normalize]
branch: feat/T-026-cost-sharing-parser
depends_on: []
design_refs: ["docs/designs/cairn.md#3-why-the-data-is-messy", "docs/designs/cairn.md#6-cost-engine-and-how-we-prove-it-is-correct", ".claude/rules/testing.md#required-tests-by-area"]
threats: [TM-16, TM-08]
---

# T-026: Parse cost-sharing cell text into typed rules

## Goal

Turn the text of one SBC cost-sharing cell ("$15 copay/visit, deductible doesn't apply", "20%
coinsurance", "No charge", "Not covered") into a typed rule the engine can use, or into an
`Unparsed` result with a reason. A phrase the grammar does not know is never mapped to a guess.

## Context

- Design section 3 lists the grammar's forms. Director decisions (2026-12-02, recorded in the
  design): spelling variants are the same form ("doesn't" for "does not", a comma for a
  semicolon, "+" for "plus" or "then", "N% coinsurance after $X copay" as copay plus
  coinsurance), and a bare copay has `deductible_applies = false` when the plan says the
  deductible does not apply to copayments.
- The plan-level exemption applies only to a bare copay. An explicit deductible phrase in the
  cell always wins, and `CopayPlusCoinsurance`, `Coinsurance` and `Free` ignore the context:
  Premera's "$150 copay/visit + 20% coinsurance" keeps `deductible_applies = true` because its
  coinsurance part is subject to the deductible (`src/test/resources/fixtures/sbc/SOURCES.md`,
  Premera "How the golden file was made").
- The three golden files (`src/test/resources/fixtures/sbc/*.golden.json`, plan format v2) are
  the answer key: 60 `cost_rules[]` entries each, 180 in all, with the typed result or `unparsed`.
- `common.Money.of(String)` accepts plain decimal text only (no `$`, no commas, at most 32
  characters, at most 10 integer digits and 2 decimals) and throws `IllegalArgumentException`
  otherwise. Rates are `BigDecimal` fractions with scale 4 (`0.2000`), named with a `Rate` suffix.
- Pure logic in `normalize.internal`: no Spring, I/O, database or logging. Wiring to `raw_cell`
  and the review items is a later card; that card maps every `UnparsedReason` to the design's
  review-item `reason_code` `unknown_phrase` (design section 5), so no design change is needed.

## Public API

```java
// normalize.internal (not public module API)
final class CostSharingParser {
  // null throws NullPointerException; blank or over 500 characters returns Unparsed(UNKNOWN_PHRASE)
  static ParsedCostRule parse(String cellText, boolean copaysExemptFromDeductible);
}
sealed interface ParsedCostRule {
  record Free(boolean deductibleApplies) implements ParsedCostRule {}
  record Copay(Money copay, boolean deductibleApplies) implements ParsedCostRule {}
  record Coinsurance(BigDecimal coinsuranceRate, boolean deductibleApplies) implements ParsedCostRule {}
  record CopayPlusCoinsurance(Money copay, BigDecimal coinsuranceRate, boolean deductibleApplies) implements ParsedCostRule {}
  record NotCovered() implements ParsedCostRule {}
  record Unparsed(UnparsedReason reason) implements ParsedCostRule {}
}
enum UnparsedReason { MINIMUM_MAXIMUM, EXTRA_CONDITION, SETTING_SPLIT, UNKNOWN_PHRASE }
```

Record constructors check their invariants: copay at least 0.00 with scale 2; rate from 0.0000
to 1.0000 with scale 4; reason not null.

## Acceptance criteria

1. Given the grammar, Then the accepted syntax is: amounts `$` then digits with optional
   thousands groups of exactly three digits (`$1,500`) and an optional `.d` or `.dd`; rates
   digits then `%` with at most two decimals (`12.5%` is `0.1250`); unit words after `/` are
   `visit`, `stay`, `admission`, `prescription` and `day`, with or without spaces around the
   slash (`copay/ stay`); `$0` and `No charge` are `Free`; `0%` coinsurance is
   `Coinsurance(0.0000)`; a straight or curly apostrophe in "doesn't"; matching is
   case-insensitive with `Locale.ROOT`, digits are ASCII only, runs of whitespace and a
   trailing period are ignored. The parser does not use `java.util.regex` (a single-pass
   tokenizer), checked by an import test.
2. Given the phrase table, Then each parses as shown (parameterized; full texts, no ellipses):

   | Text | Exempt | Result |
   | --- | --- | --- |
   | `No charge` | no | Free(false) |
   | `No charge; deductible does not apply` | no | Free(false) |
   | `No charge after deductible` | no | Free(true) |
   | `$0` | no | Free(false) |
   | `$30 copay/visit; deductible does not apply` | no | Copay(30.00, false) |
   | `$15 copay/visit, deductible doesn't apply` | no | Copay(15.00, false) |
   | `$50 copay after deductible` | yes | Copay(50.00, true) |
   | `$15 / visit` | no | Copay(15.00, true) |
   | `$25 copay/visit` | yes | Copay(25.00, false) |
   | `$200 / admission` | no | Copay(200.00, true) |
   | `20% coinsurance` | yes | Coinsurance(0.2000, true) |
   | `20% coinsurance after deductible` | no | Coinsurance(0.2000, true) |
   | `20% coinsurance; deductible does not apply` | no | Coinsurance(0.2000, false) |
   | `10% coinsurance, deductible doesn't apply` | no | Coinsurance(0.1000, false) |
   | `$250 copay then 20% coinsurance` | no | CopayPlusCoinsurance(250.00, 0.2000, true) |
   | `$250 copay/admission plus 20% coinsurance` | no | CopayPlusCoinsurance(250.00, 0.2000, true) |
   | `$150 copay/visit + 20% coinsurance` | yes | CopayPlusCoinsurance(150.00, 0.2000, true) |
   | `10% coinsurance after $200 copay/ stay, deductible doesn't apply` | no | CopayPlusCoinsurance(200.00, 0.1000, false) |
   | `Not covered` | no | NotCovered |
   | `$15 / banana` | no | Unparsed(UNKNOWN_PHRASE) |
   | `See your plan document` | no | Unparsed(UNKNOWN_PHRASE) |

3. Given a cell the grammar does not cover, Then its reason is decided in this order:
   `MINIMUM_MAXIMUM` (the words "minimum" and "maximum"), then `EXTRA_CONDITION` (a recognized
   form followed by more text: a `;` clause or a "for ..." qualifier), then `SETTING_SPLIT` (a
   label ending in `:` such as "Outpatient:", "Office Visit:", "Hospital-based:", "Non-pref.
   generic:", or "(retail)" / "(mail)" / "(mail order)" markers), then `UNKNOWN_PHRASE`. Every
   distinct unparsed text in the golden files has this expected reason (parameterized):

   | Golden text | Reason |
   | --- | --- |
   | `30% coinsurance with minimum & maximum/prescripti on, deductible doesn't apply: $10 minimum & $100 maximum (retail), $20 minimum & $200 maximum (mail order)` | MINIMUM_MAXIMUM |
   | the same with `40%` | MINIMUM_MAXIMUM |
   | `10% coinsurance after $200 copay/ stay, deductible doesn't apply; copay waived for newborn hospital expenses` (and the 40% one) | EXTRA_CONDITION |
   | `$15 / visit for refractive exam` | EXTRA_CONDITION |
   | `Office: $15 copay/visit, deductible doesn't apply: other outpatient services: no charge` | SETTING_SPLIT |
   | `$15 (retail); $45 (mail order) / prescription`, `$30 (retail); $90 (mail order) / prescription` | SETTING_SPLIT |
   | `Outpatient: $15 / visit Inpatient: $200 / admission` | SETTING_SPLIT |
   | `$9 copay/prescription (retail), $27 copay/prescription (mail)` | SETTING_SPLIT |
   | `$9 copay/prescription + 40% coinsurance (retail), not covered (mail)` | SETTING_SPLIT |
   | `30% copay/prescription + 40% coinsurance (retail), not covered (mail)` | SETTING_SPLIT |
   | both Premera `Non-pref. generic: ...` cells | SETTING_SPLIT |
   | both Premera `Hospital-based: ... Freestanding center: ...` cells | SETTING_SPLIT |
   | `Office Visit: $25 copay/visit Facility: 20% coinsurance` | SETTING_SPLIT |
   | `Outpatient: $50 copay/visit Inpatient: 20% coinsurance` | SETTING_SPLIT |
   | `Applicable cost as noted above for generic or brand drugs` | UNKNOWN_PHRASE |
   | `Applicable Preferred generic or Preferred brand cost shares apply.` | UNKNOWN_PHRASE |

4. Given every `cost_rules[]` entry in the three golden files, When its `source.text` is parsed
   with the plan's context (Premera exempt, Kaiser and Aetna not), Then the result equals the
   expected `ParsedCostRule` built from the entry by a small helper (`GoldenRule.toExpected`,
   unit-tested on its own; no `if` or `switch` in the test body), compared with `isEqualTo` (the
   records hold money at scale 2 and rates at scale 4). The test asserts exactly 180 cases and
   does no extra normalization of the text.
5. Given text that would make `Money` throw (an amount with more than 10 integer digits, a
   malformed group such as `$1,5000` or `$1,50`, more than two decimals such as `$15.005`), a
   rate above 100%, or two different amounts for the same role in a cell without setting
   markers, Then the parser returns `Unparsed(UNKNOWN_PHRASE)` and never lets an exception
   escape. The same amount repeated for the same role is also `UNKNOWN_PHRASE`.
6. Given property tests (`CostSharingParserProperties`, `SplittableRandom(SEED)`, 1,000 inputs,
   ADR 0006; the generator has its own unit test), Then for inputs up to 2,000 characters mixing
   real fragments, digits, `$`, `%`, `,`, `/`, whitespace and noise: parsing never throws, is
   deterministic, copays are non-negative with scale 2, rates are in 0..1 with scale 4, an
   `Unparsed` reason is never null, and a valid phrase wrapped in whitespace or with a trailing
   period parses the same as the bare phrase. Each call runs under
   `assertTimeoutPreemptively(1 second)`; pathological inputs (2,000 `$`, 2,000 `9`, 2,000
   spaces, `$1,1,1,...`, `%%%...`, 400 repeats of `copay `, of `after deductible `, and of `/`)
   each return within that bound.
7. Given the class, Then it imports no logger and no `java.util.regex` (an import test), and no
   exception message it creates contains cell text.

## Out of scope

- Multi-part cells (T-024): here they return `Unparsed` with the reasons above.
- Limits cells and reading the plan-level exemption from page 1 (the normalize mapping card).
- Persistence, review items, Spring wiring.

## Files

| Action | Path | Purpose |
| --- | --- | --- |
| create | `src/main/java/app/cairn/normalize/internal/CostSharingParser.java` | the tokenizer and grammar |
| create | `src/main/java/app/cairn/normalize/internal/ParsedCostRule.java` | sealed results |
| create | `src/main/java/app/cairn/normalize/internal/UnparsedReason.java` | reasons |
| create | `src/test/java/app/cairn/normalize/internal/CostSharingParserTest.java` | criteria 1, 2, 3, 5 |
| create | `src/test/java/app/cairn/normalize/internal/CostSharingParserGoldenTest.java`, `GoldenRule.java`, `GoldenRuleTest.java` | criterion 4 |
| create | `src/test/java/app/cairn/normalize/internal/CostSharingParserProperties.java`, `CellTextGenerator.java`, `CellTextGeneratorTest.java` | criterion 6 |
| create | `src/test/java/app/cairn/normalize/internal/CostSharingParserImportsTest.java` | criteria 1, 7 |

## Data

- None.

## Tests required

| Test | Level | Covers criteria |
| --- | --- | --- |
| `CostSharingParserTest` | unit | 1, 2, 3, 5 |
| `CostSharingParserGoldenTest` with `GoldenRuleTest` | golden | 4 |
| `CostSharingParserProperties` with `CellTextGeneratorTest` | property | 6 |
| `CostSharingParserImportsTest` | architecture | 1, 7 |

## Security and privacy

- Trust boundaries touched: text extracted from documents.
- Threats: TM-16 (input capped at 500 characters, `Money` never throws through, no regex
  backtracking), TM-08 (no logging; no cell text in exception messages).
- Personal data: none stored.

## Gates

All gates in `/verify-gates` must pass. This card makes `normalize` hold code for the first time;
its 80% line-coverage gate applies, and the parser alone must keep it above 80%.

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

- Readiness review of 2026-12-04 (T-026-1 to T-026-14) shaped this card.
