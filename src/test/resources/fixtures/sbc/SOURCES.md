# SBC fixture sources

Fixture PDFs are public Summaries of Benefits and Coverage. They are not committed: each is
listed in `MANIFEST` with its SHA-256 and URL, and `scripts/fixtures/fetch-sbc-fixtures.sh`
downloads it into the git-ignored `pdf/` folder and fails unless the SHA-256 matches.

## kaiser-seattle-most-standard-2026.pdf

| Field | Value |
| --- | --- |
| Plan | City Of Seattle – Most Standard (HMO), coverage period 01/01/2026 – 12/31/2026 |
| Publisher | City of Seattle, Human Resources (Benefits); plan underwritten by Kaiser Foundation Health Plan of Washington |
| Source URL | https://www.seattle.gov/documents/Departments/HumanResources/Benefits/Kaiser/2026_SBC_Most_Standard.pdf |
| SHA-256 | `cacff9d7d4ae49c5ed12521655cfabd0b6e6293a1745f3a347c38968a6efe6a2` |
| Size and pages | 355,745 bytes, 6 pages, PDF 1.7, text layer present (form number RQ-208709-1) |
| Fetched | 2026-11-23 (research), re-fetched 2026-11-30; same SHA-256 both times |
| Personal data | None. It is the blank plan summary an employer publishes for all employees: no member name, ID, address or claims |
| Golden file | `kaiser-seattle-most-standard-2026.golden.json`, format `src/main/resources/schema/cairn-plan-v2.json` (moved from v1 in T-023) |

### How the golden file was made

- Cell text was read from page images rendered by Apache PDFBox 3.0.5 and checked against
  PDFBox's text extraction. `source.text` is the cell text with line breaks joined by single
  spaces and runs of whitespace collapsed; nothing else is changed, so typos in the PDF stay
  (for example "guidelines , when" and "process..").
  A word hyphenated at a line end keeps the joining space: "60-" then "day" becomes "60- day"
  in the rehabilitation and habilitation notes.
- A cell split across a page break has `page` and `end_page`; its `text` is the two halves
  joined, without the page footer and repeated header between them.
- Types follow the section 3 grammar, plus the director's bare-copay form (2026-11-30):
  "$15 / visit" and "$200 / admission" are `copay` with `deductible_applies = true`.
- "Emergency room care" maps to `er_facility`; `er_physician` is listed in `not_printed`
  (director, 2026-11-30).
- A limitations cell that says "None" is recorded as `limits_note: null`.
- The deductible cell says "$0" with no tier split; it is recorded for both the individual and
  the family tier, in network. The SBC prints no out-of-network deductible or out-of-pocket
  limit, so none is recorded.

### Cells the grammar does not cover (for the parser card)

Recorded as `unparsed` with their raw text, never mapped to a guess (all in network):

| Service | Cell text |
| --- | --- |
| `generic_rx` | $15 (retail); $45 (mail order) / prescription |
| `preferred_brand_rx` | $30 (retail); $90 (mail order) / prescription |
| `non_preferred_brand_rx` | Applicable Preferred generic or Preferred brand cost shares apply. |
| `specialty_rx` | Applicable Preferred generic or Preferred brand cost shares apply. |
| `rehabilitation` | Outpatient: $15 / visit Inpatient: $200 / admission |
| `habilitation` | Outpatient: $15 / visit Inpatient: $200 / admission |
| `child_eye_exam` | $15 / visit for refractive exam |

Worth noting for the engine: preventive care shows "$15 / visit" in network, and the limitation
says services that are not preventive may cost more. That is what the SBC prints, so the golden
file records it as a copay.

### Checks

| Check | Who | When | Result |
| --- | --- | --- | --- |
| Every value against the page images (30 service rows x 2 networks, 4 limits, 3 coverage examples, header) | Orchestrator | 2026-11-30 | All values match. All 130 `source.text` values are found in the PDFBox text (the two page-spanning cells checked half by half). The file validates against `cairn-plan-v1.json` (Draft 2020-12, checked locally with `jsonschema` 4.23.0; eight deliberately broken copies are rejected) |
| Ten values re-checked against the PDF (p1 plan type and out-of-pocket, p2 preventive, generic_rx, out-of-network ER and the ER note to p3, p3 out-of-network ambulance and the habilitation note to p4, p4 DME, p6 fracture and baby totals) | Independent reviewer | 2026-11-30 | All ten match; all 30 rows present for both networks |
| Five values spot-checked against the PDF (p1 out-of-pocket limit, p2 emergency room care both networks, p3 hospital facility fee, p4 durable medical equipment, p6 Peg's copayments, limits and total) | Director | 2026-11-30 | All five match |

### Plan format v2 validation (T-023)

The golden file moved from `cairn-plan-v1.json` to `cairn-plan-v2.json`. The only changes to the
golden file are `schema_version` `"1"` to `"2"` and `"open_ended": false` added to
`coverage_period`. Version 1 is unchanged, and the pre-move golden file still validates under it.

Checked locally on 2026-12-03 with Python 3.14.8 and `jsonschema` 4.23.0 (Draft 2020-12, with the
format checker on), in a throwaway virtualenv and temp folder outside the repo (`$W`):

```
python3 -m venv $W/venv && $W/venv/bin/pip install 'jsonschema==4.23.0'
$W/venv/bin/python -I $W/scripts/validate.py <schema> <files...>
```

`validate.py` runs `Draft202012Validator.check_schema` on the schema, then reports each file as
VALID or REJECTED with the first error. `make_broken.py` writes the broken copies below from the
golden file into `$W/broken` (not committed). T-006's eight copies were not itemized in this file,
so the three T-006-style copies (6 to 8) are one each of a bad money pattern, an unknown field and
a bad date.

| Check | Schema | Result |
| --- | --- | --- |
| Kaiser golden file (v2) | v2 | VALID |
| Kaiser golden file (v2) | v1 | REJECTED (`'1' was expected`) |
| Kaiser golden file as it was in v1 | v1 | VALID |
| 1 `rx_oop_max` limit with amount `"1200"` | v2 | REJECTED (not valid under any of the given schemas) |
| 2 `end` null with `open_ended` false | v2 | REJECTED (`None is not of type 'string'`) |
| 3 `end` set with `open_ended` true | v2 | REJECTED (`'2026-12-31' is not of type 'null'`) |
| 4 limit kind `rx_copay` | v2 | REJECTED (not one of the four kinds) |
| 5 `schema_version` `"1"` | v2 | REJECTED (`'2' was expected`) |
| 6 a copay of `"15"` (not two places) | v2 | REJECTED (not valid under any of the given schemas) |
| 7 unknown top-level field | v2 | REJECTED (additional properties not allowed) |
| 8 `start` `2026-13-01` | v2 | REJECTED (`not a 'date'`) |
| Control: golden plus `rx_deductible` 250.00 and `rx_oop_max` 1200.00 | v2 | VALID |
| Control: `end` null with `open_ended` true | v2 | VALID |

## aetna-seattle-most-preventive-2026.pdf

| Field | Value |
| --- | --- |
| Plan | THE CITY OF SEATTLE - MOST CITY: Aetna Choice POS II - Preventive Plan, coverage period 01/01/2026 – 12/31/2026 |
| Publisher | City of Seattle, Human Resources (Benefits); plan administered by Aetna |
| Source URL | https://www.seattle.gov/documents/Departments/HumanResources/Benefits/Aetna/2026_MOST_Preventive_SBC.pdf |
| SHA-256 | `76fafe6a8e4d455e616ad4bd2bfce1b53558be037df9e56c8d889eb57c723291` |
| Size and pages | 899,605 bytes, 10 pages: the SBC is pages 1 to 7, pages 8 to 10 are accessibility and language-assistance notices; not encrypted, text layer present |
| Fetched | 2026-12-02 (opened with PDFBox 3.0.8 in a throwaway JVM) |
| Personal data | None. It is the blank plan summary an employer publishes for all employees: no member name, ID, address or claims |
| Golden file | `aetna-seattle-most-preventive-2026.golden.json`, format `src/main/resources/schema/cairn-plan-v2.json` |


### How the golden file was made

- Cell text was read from page images rendered by Apache PDFBox 3.0.8 (110 dpi) and checked
  against PDFBox's text extraction: every `source.text` and `limits_note.text` is found in the
  page's extracted text after collapsing whitespace. The Kaiser conventions apply (lines joined
  by single spaces, nothing else changed), so a word broken without a hyphen keeps the space
  ("maximum/prescripti on"), and a hyphen at a line end keeps it ("non- emergency").
- Format: plan format v2 (`cairn-plan-v2.json`, T-023).
- Types follow the section 3 grammar with the director's spelling variants (2026-12-02):
  "doesn't" for "does not", a comma for a semicolon, "+" for plus, and "N% coinsurance after $X
  copay" as `copay_plus_coinsurance`. A cell with extra conditions, a split by setting
  (office or facility, outpatient or inpatient, hospital-based or freestanding, retail or mail),
  or a minimum and maximum is `unparsed`, never mapped to a guess.
- "Emergency room care" maps to `er_facility`; `er_physician` is listed in `not_printed`
  (director, 2026-11-30). A limitations cell that says "None" or is empty is `limits_note: null`;
  a note that spans several rows is repeated on each.
- Networks: "In-Network Provider" is `in_network`, "Out-of-Network Provider" is `out_of_network`.
- Insurer: the SBC prints the Aetna logo as an image and no underwriter sentence, so `insurer` is
  "Aetna" with the plan-name line as its source.
- The out-of-pocket cell prints a separate "Prescription drugs: Individual $1,200 / Family
  $3,600" limit, recorded as `rx_oop_max` in network (prescriptions are not covered out of
  network).

### Cells the grammar does not cover (for the parser and multi-part cell cards)

| Service | Network | Page | Cell text |
| --- | --- | --- | --- |
| `generic_rx` | in | 2 | 30% coinsurance with minimum & maximum/prescripti on, deductible doesn't apply: $10 minimum & $100 maximum (retail), $20 minimum & $200 maximum (mail order) |
| `preferred_brand_rx`, `non_preferred_brand_rx` | in | 3 | 40% coinsurance with minimum & maximum/prescripti on, deductible doesn't apply: $10 minimum & $100 maximum (retail), $20 minimum & $200 maximum (mail order) |
| `specialty_rx` | in | 3 | Applicable cost as noted above for generic or brand drugs |
| `mental_health_outpatient` | both | 4 | Office: $15 copay/visit, deductible doesn't apply: other outpatient services: no charge |
| `childbirth_facility` | in | 4 | 10% coinsurance after $200 copay/ stay, deductible doesn't apply; copay waived for newborn hospital expenses |
| `childbirth_facility` | out | 4 | 40% coinsurance after $200 copay/ stay, deductible doesn't apply; copay waived for newborn hospital expenses |

Coverage examples that reach these rows (CMS claim categories in
`src/main/resources/rules/sbc-coverage-examples.yaml`): all three. Having a baby uses
`generic_rx` and `childbirth_facility`; managing diabetes uses the prescription rows; a simple
fracture uses `generic_rx`. Under the current grammar all three are `unmappable`; T-024
(multi-part cells) is meant to make baby and fracture parse.

### Checks

| Check | Who | When | Result |
| --- | --- | --- | --- |
| Every value against the page images (30 service rows x 2 networks, limits, 3 coverage examples, header); every source text found in PDFBox text; validates against `cairn-plan-v2.json` (`jsonschema` 4.23.0) | Orchestrator | 2026-12-03 | All values match; 128 source texts found; VALID |
| No member data (PDFBox 3.0.8 text and metadata scan; no form fields, no member identifiers) | Independent reviewer and security reviewer | 2026-12-02 | None found |

## premera-standard-ppo-2026.pdf

| Field | Value |
| --- | --- |
| Plan | Premera Blue Cross: Standard PPO, beginning on or after 01/01/2026 |
| Publisher | Premera Blue Cross |
| Source URL | https://www.premera.com/documents/053632_2026.pdf |
| SHA-256 | `51e1704958c19fd43ee1f36916ab08989fa4185d0659c2918e6ffa4036cf57ed` |
| Size and pages | 1,325,804 bytes, 7 pages: the SBC is pages 1 to 6, page 7 is a nondiscrimination notice; not encrypted, text layer present. The PDF title metadata says "Standard PPO SBC SEBB" (Washington school employees' plan) while page 1 says "Premera Blue Cross: Standard PPO" |
| Fetched | 2026-12-02 (opened with PDFBox 3.0.8 in a throwaway JVM) |
| Personal data | None. It is the blank plan summary the insurer publishes for all members: no member name, ID, address or claims |
| Golden file | `premera-standard-ppo-2026.golden.json`, format `src/main/resources/schema/cairn-plan-v2.json` |


### How the golden file was made

- Cell text was read from page images rendered by Apache PDFBox 3.0.8 (110 dpi) and checked
  against PDFBox's text extraction: every `source.text` and `limits_note.text` is found in the
  page's extracted text after collapsing whitespace. The Kaiser conventions apply (lines joined
  by single spaces, nothing else changed), so a word broken without a hyphen keeps the space,
  and a hyphen at a line end keeps it.
- Format: plan format v2 (`cairn-plan-v2.json`, T-023).
- Types follow the section 3 grammar with the director's spelling variants (2026-12-02):
  "doesn't" for "does not", a comma for a semicolon, "+" for plus, and "N% coinsurance after $X
  copay" as `copay_plus_coinsurance`. A cell with extra conditions, a split by setting
  (office or facility, outpatient or inpatient, hospital-based or freestanding, retail or mail),
  or a minimum and maximum is `unparsed`, never mapped to a guess.
- "Emergency room care" maps to `er_facility`; `er_physician` is listed in `not_printed`
  (director, 2026-11-30). A limitations cell that says "None" or is empty is `limits_note: null`;
  a note that spans several rows is repeated on each.
- Networks: "Network Provider" is `in_network`, "Out-of-Network Provider" is `out_of_network`.
- Coverage period: "Beginning on or after 01/01/2026" prints no end date, so the period is
  `open_ended: true` with `end: null` (director, 2026-12-02, decision 1a); no end is filled in.
- Page 1 says the deductible does not apply to copayments, so a bare copay ("$25 copay/visit",
  "$50 copay/visit") has `deductible_applies: false` (director, 2026-12-02, decision 2a). The
  emergency room cell "$150 copay/visit + 20% coinsurance" keeps `deductible_applies: true`,
  because its coinsurance part is subject to the deductible; the engine card must apply the
  deductible to the coinsurance part only.
- The pharmacy deductible ("For pharmacy: In-network: $250 Individual / $750 Family.
  Out-of-network: $250 Individual / $750 Family") is recorded as `rx_deductible`. The
  out-of-network out-of-pocket limit "Not Applicable" is `unlimited: true`.
- The single row "Non-preferred generic drugs / Non-preferred brand drugs / Non-preferred
  specialty drugs" is mapped to `non_preferred_brand_rx` (unparsed). Its out-of-network cell for
  preferred brand drugs reads "30% copay/prescription", as printed.
- The coverage examples print "*$400" and "*$1,300" for deductibles, the asterisk pointing to the
  pharmacy deductible; `source.text` keeps the asterisk.

### Cells the grammar does not cover (for the parser and multi-part cell cards)

| Service | Network | Page | Cell text |
| --- | --- | --- | --- |
| `generic_rx` | in | 2 | $9 copay/prescription (retail), $27 copay/prescription (mail) |
| `generic_rx` | out | 2 | $9 copay/prescription + 40% coinsurance (retail), not covered (mail) |
| `preferred_brand_rx` | out | 2 | 30% copay/prescription + 40% coinsurance (retail), not covered (mail) |
| `non_preferred_brand_rx` | in | 2 | Non-pref. generic: 50% coinsurance Non-pref. brand: 50% coinsurance Non-pref. specialty: 50% coinsurance |
| `non_preferred_brand_rx` | out | 2 | Non-pref. generic: 50% coinsurance + 40% coinsurance (retail), not covered (mail) Non-pref. brand: 50% coinsurance + 40% coinsurance (retail), not covered (mail) Non-pref. specialty: Not covered |
| `urgent_care` | in | 3 | Hospital-based: $150 copay/visit + 20% coinsurance Freestanding center: 20% coinsurance |
| `urgent_care` | out | 3 | Hospital-based: $150 copay/visit + 20% coinsurance Freestanding center: 50% coinsurance |
| `mental_health_outpatient` | in | 3 | Office Visit: $25 copay/visit Facility: 20% coinsurance |
| `rehabilitation`, `habilitation` | in | 4 | Outpatient: $50 copay/visit Inpatient: 20% coinsurance |

Coverage examples that reach these rows (CMS claim categories in
`src/main/resources/rules/sbc-coverage-examples.yaml`): all three. Having a baby uses
`generic_rx`; managing diabetes uses the prescription rows; a simple fracture uses `generic_rx`
and `rehabilitation`. Under the current grammar all three are `unmappable`; T-024 (multi-part
cells) is meant to make baby and fracture parse.

### Checks

| Check | Who | When | Result |
| --- | --- | --- | --- |
| Every value against the page images (30 service rows x 2 networks, limits, 3 coverage examples, header); every source text found in PDFBox text; validates against `cairn-plan-v2.json` (`jsonschema` 4.23.0) | Orchestrator | 2026-12-03 | All values match; 130 source texts found; VALID |
| No member data (PDFBox 3.0.8 text and metadata scan; no form fields, no member identifiers) | Independent reviewer and security reviewer | 2026-12-02 | None found |

## Services table expectation files (T-028b)

`<fixture>.services-table.json` (one per fixture above, format `services-table.schema.json`,
Draft 2020-12): the 30 service rows of each services table in page and row order, with the service
text, the golden services, both network texts, Kaiser's limitations text, and Kaiser's continuation
cells on pages 3 and 4. Checked by `ServicesTableGoldenIT` and `ServicesTablePerturbationIT`.

| Check | Who | When | Result |
| --- | --- | --- | --- |
| services-table expectation files | Implementer, then orchestrator | 2026-12-16 | Built by the implementer from the fixture PDFs; hand-checked by the orchestrator on 2026-12-16 against an independent reading (90 rows, all fields equal; network texts equal to the golden source.text) |
