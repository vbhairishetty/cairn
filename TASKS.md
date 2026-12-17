# Cairn backlog

Status values: DRAFT, READY, IN_PROGRESS, IN_REVIEW, DONE, BLOCKED.
Cards live in `docs/tasks/`. The orchestrator keeps this file in sync; the director approves
cards (DRAFT to READY) in `/plan-day`.

## Day 1: design, gates and foundations

| Id | Title | Agent | Status | Depends on |
| --- | --- | --- | --- | --- |
| - | Design draft and review of `docs/designs/cairn.md` (`/design-review`) | orchestrator + design-reviewer | DONE (PR #1) | - |
| T-001 | Maven project skeleton with Spring Boot, Spring Modulith, Spotless, Error Prone, JaCoCo | junior-implementer | DONE (PR #2) | design PR merged |
| T-002 | Modularity test and module root packages for all modules | sde1-implementer | DONE (PR #13) | T-001 |
| T-003 | `docker-compose.yml` (Postgres with pgvector, ports on `127.0.0.1` only) and first Flyway migration | sde1-implementer (medium risk: TM-07, credentials) | DONE (PR #14) | T-001 |
| T-004 | CI workflow: build, gates, CodeQL, dependency review; Dependabot config; jqwik behavioral check | sde1-implementer | DONE (PR #7) | T-001, T-009 |
| T-005 | `common.Money` and `SourceRef` value types with property tests | sde2-implementer | DONE (PR #16) | T-002 |
| T-006 | Golden JSON for the first SBC fixture and `cairn-plan-v1.json` schema, checked by hand | orchestrator | DONE (PR #17) | - |
| T-007 | Find and cite the CMS coverage-example claim data; draft `sbc-coverage-examples.yaml` | orchestrator | DONE (PR #6) | - |
| T-008 | README and Apache-2.0 license | junior-implementer | DONE (PR #3) | T-001 |
| T-009 | Remove jqwik, ban it in the build, reword rule 5 | sde1-implementer | DONE (PR #4) | T-001 |
| T-010 | Retry the Maven wrapper download in CI | sde1-implementer | DONE (PR #11, #12) | T-004 |
| T-011 | Reuse a verified Maven distribution in CI | sde1-implementer | DONE (PR #15) | T-010 |
| T-012 | Upload endpoint with limits, generated storage and SHA-256 dedupe | sde2-implementer | DONE (PR #26) | T-003, T-005, T-013 |
| T-013 | Job queue and worker with `SKIP LOCKED`, leases and retries | sde2-implementer | DONE (PR #18) | T-003 |
| T-014 | Local-network defenses: bind address, Host check, CSRF and security headers | sde1-implementer | DONE (PR #28) | T-012 |
| T-015 | JSON logs with scrubbing and `LogPrivacyTest` | sde1-implementer | DONE (PR #19) | - |
| T-016 | Replace the README and remove the Ollama exception from v0.1.0 | orchestrator | DONE (PR #20) | - |
| T-017 | Fix the flaky `JobWorkerPauseIT` idle test | sde1-implementer | DONE (PR #29) | - |
| T-018 | Store raw cells and publish `CellsExtracted` from the extraction job | sde2-implementer | DONE (PR #31) | - |
| T-019 | Extract text lines from PDFs in an isolated child process | sde2-implementer | DONE (PR #35) | T-018, T-020 |
| T-020 | Aetna and Premera SBC fixtures, CI fetch, no-PDF guard | sde1-implementer | DONE (PR #30) | - |
| T-021 | Hand-checked golden files for the Aetna and Premera SBCs | orchestrator | DONE (PR #33) | T-020, T-023 |
| T-022 | Make the foreign-host large-body test independent of socket buffers | sde1-implementer | DONE (PR #34) | - |
| T-023 | Plan format version 2: pharmacy limits and open-ended coverage periods | sde1-implementer | DONE (PR #32) | - |
| T-025 | Bound every request in the upload-limits test and confirm the parse time limit under load | sde1-implementer | DONE (PR #36) | - |
| T-026 | Parse cost-sharing cell text into typed rules | sde2-implementer | DONE (PR #37) | - |
| T-027 | Tag each extracted line with its SBC section and refuse non-SBCs | sde2-implementer | DONE (PR #38) | - |
| T-032 | Create an extraction job only for SBC uploads | sde1-implementer | DONE (PR #39) | - |
| T-029 | Shared plan types and the validated plan the engine reads (D2a) | sde2-implementer | DONE (PR #43) | - |
| T-028a | Collect table shapes in the extraction child; allow table cells | sde2-implementer | DONE (PR #44) | - |
| T-028b | Read the SBC services table into rows and columns | sde2-implementer | DONE (PR #47) | T-028a |
| T-033 | Make CI survive Maven Central rate limiting | junior-implementer | DONE (PR #45) | - |
| T-030 | Compute a plan's yearly cost with the six-step engine | sde2-implementer | DONE (PR #46) | T-029 |
| T-031a | Raise the engine's usage count cap to 2,001 so the High scenario fits | sde1-implementer | DONE (PR #48) | T-030 |
| T-031b | Give every plan its low, expected, high and worst-case cost | sde2-implementer | IN_REVIEW (PR #50) | T-031a |
| T-034a | Expose extracted cells to normalize and create the normalize plan tables | sde1-implementer | DONE (PR #49) | T-028b |
| T-034b | Turn an extracted SBC's services table into a plan and its cost rules | sde2-implementer | IN_PROGRESS | T-034a |

## Day 2 onward

Created each morning with `/plan-day` from the roadmap in `docs/designs/cairn.md`. v0.1.0
moved to Wed Dec 2, 2026 (director decision, Nov 23).

Plan for Mon Nov 23, approved: T-007, T-004, T-002, T-003, T-005, T-006, in that order.

## Notes for later cards

- Delete-everything card (T-034a): call `RawCells.deleteAll` first, then `NormalizedPlans.deleteAll`,
  both outside any transaction (each refuses to run inside one). The raw-cell wipe waits for any
  extraction still writing, and that writer also writes normalized rows (T-034b), so the plan wipe
  must come after it.
  `DeleteAllSecurityTest` must include the concurrent-writer case: a writer past its re-check
  writes a plan row while delete-all waits; afterwards no `normalize.plan` rows remain (T-034a
  security L1).
- Re-extract and per-document delete cards (T-034a security S4): remove that document's normalized
  plan through a normalize API; `plan.document_id` and the `*_cell_id` columns have no cross-schema
  foreign keys.
- T-037 validate card (T-034a review R7, director decision needed): how `validate` treats the
  `plan_issue` reasons `duplicate_service_row`, `unmapped_service_row` and
  `services_page_not_read`. Only `ambiguous_network_columns` has an approved rule (a review item
  on the plan, director 2a); a missing rule otherwise makes the estimate incomplete (design
  section 6).
- Day 7 README card: include the known-limitations table from design section 13 (deferred
  from T-008, review findings R6 and N3).
- T-004: the Dependabot config must ignore `net.jqwik:*` (ADR 0006).
- T-004: add a behavioral CI check for the jqwik ban: copy the whole repo (pom and `.mvn/`), add
  `net.jqwik:jqwik` as a direct dependency, run `./mvnw validate` with an explicit command line
  and empty `MAVEN_OPTS`, and require it to fail with the ban message (`net.jqwik is banned`),
  not just any failure (T-009 review, director decision; N1).
  The same job also runs the real repo's `./mvnw test` and fails if the output contains
  "jqwik" anywhere other than the test class name `JqwikBanSecurityTest` (T-009 review R10, N4).
  This also closes the known guard gaps: Surefire excludes that skip the guard tests, an
  edited `mvnw.cmd`, build extensions declared in the pom, and a system-scope dependency
  pointing at a cached jqwik jar (T-009 review N2, D2, D3; security S1 round 8).
- Engine card: CMS claims list one visit as several same-day lines (for example the fracture ER
  visit: ambulance, facility, x-ray, treatment). Define whether a copay applies per visit or
  per line before writing the reconciliation tests (T-007).
- Follow-up for the jqwik ban (T-004 review N4 to N6, Low): in `jqwik-ban-check.sh`, require
  `.mvn/maven.config` absent or blank, `.mvn/extensions.xml` absent, no committed `*.jar` or
  `*.zip`, and no `.jqwik-database` anywhere in the tree; in BuildGuard, reject Surefire and
  Failsafe `workingDirectory`. Take it when convenient; each gap needs a deliberate edit.
- First feature cards for `documents`, `profile` and `validate` (T-002 security review S1 to S3,
  Low): root-package APIs return IDs and value types, never file paths, raw document text or
  entities; any change to a `package-info.java` (named interfaces, wildcards, widened
  `allowedDependencies`, open modules) needs an ADR and must keep the table-pinning test in
  `ModularityTest` green; the `app.cairn` root package holds only `CairnApplication`.
- Day 6 app-service and Dockerfile card (T-003 security review S4, S5, Low): the app connects
  as a non-superuser role that owns only the module schemas (IT asserts `rolsuper` is false;
  new threat entry); document that the password belongs only in `CAIRN_DB_PASSWORD` and fail
  at startup if `CAIRN_DB_URL` contains `password=`, because Flyway logs the URL.
- Upload card for `documents` (T-003 review R6, Low): `char(64)` pads short values, so
  validate `sha256` as 64 lowercase hex characters in code or with a check in a new migration.
- Cleanup (T-003 review R7, Low): `testcontainers-junit-jupiter` is unused and `flyway-core`
  is redundant with `spring-boot-starter-flyway`; drop them when a card next touches `pom.xml`.
- Next card touching `EnvExampleTest` (T-003 security review S8, Low): Compose's dotenv parser
  also accepts `KEY: value`, so match the separator as `\s*[=:]` and add a case with
  `CAIRN_DB_PASSWORD: change-me` after the empty line.
- Next card touching `scripts/ci/` (T-011 reviews, Low): the local test should
  `unset MVNW_USERNAME MVNW_PASSWORD MVNW_REPOURL MVNW_VERBOSE CAIRN_MAVEN_DIST_DIR
  MAVEN_USER_HOME` at the top, so a caller's wrapper credentials cannot send it to the network
  (security S5); optionally split the Maven zip cache into `actions/cache/restore` and
  `actions/cache/save` so a failing job still saves the verified zip (review R2, director call).
- First card that maps `SourceRef` to or from JSON (T-005 security review S2, Low): cap the
  nesting depth of `Computed` (Jackson `StreamReadConstraints.maxNestingDepth` or a depth check),
  so deep input is rejected with a 400 or IAE, not a `StackOverflowError`.
- Log-privacy test card (T-005 security review S3, Low): `Money` and `SourceRef` records print
  their values in `toString`; never log them or put them in exception text, and include fixture
  amounts and assumption labels in the values `LogPrivacyTest` scans for.
- First mapper that builds `Money` from a `BigDecimal` with an exponent (T-005 round 2 note):
  zero with a positive exponent of 10 or more (`0E+10` and up) counts as 11 or more integer
  digits and is rejected (a rate rejects `0E+4` and up; probed); normalize such zeros before calling
  `Money.of` if they can occur. Also (security S4, Low): `precision()` costs about 0.1 to 0.3 s
  on a BigDecimal with a million-digit unscaled value; if a mapper can build such values, add a
  `unscaledValue().bitLength()` pre-check. Text input is already capped at 32 characters.
- Engine card (T-006 review R2, Medium; needs a director decision): a single "Emergency room
  care" row maps to `er_facility` and `er_physician` is not printed (director, 2026-11-30), but
  the High scenario (design line ~377) and CLI `--er N` (line ~444) add both `er_facility` and
  `er_physician` events, and a missing rule makes the estimate incomplete and never ranked. So
  every SBC on the current federal template could never be ranked in High or with `--er`. The
  data model also has nowhere to store `not_printed`. Decide how a not-printed `er_physician` is
  priced (for example, covered by the `er_facility` rule) before the engine card is written;
  this joins the per-visit copay question below.
- Engine card (T-006 review R8, Low): this SBC prints "$15 / visit" for in-network preventive
  care, while engine step 1 makes in-network preventive care $0. Show why the estimate differs
  from the printed rule.
- Parser and normalize cards (T-006 reviews, Low): an overall deductible with no tier split is
  recorded for both tiers only when it is "$0"; any other amount without a tier goes to review
  (R5). `deductible_applies` is null for `not_covered` and `unparsed` in the plan format, but the
  `cost_rule` column is a plain `boolean`; align them (R9). Coverage-example sources are text
  only ("$0" appears 13 times on page 6) until cell IDs exist (R7).
- JSON Schema validator card (T-023 security S1, S2): validate every `*.golden.json` against the
  version its `schema_version` names, with the T-023 broken copies as negative cases, in a
  `*GoldenTest`; run it with outbound network blocked (a resource loader that fails on any
  `http(s):` URI) and add a threat entry for a validator that fetches remote content.
- JSON Schema validator card (T-006 reviews, Low): the validator ADR must disable remote
  retrieval and load the 2020-12 meta-schema from the classpath (security S4; the `$id` is now
  `urn:cairn:schema:plan:v1`); turn on format checking; add code checks for what JSON Schema
  cannot express: unique (`service`, `network`), unique scenario, end date not before start,
  `end_page` not before `page`, and non-empty `cost_rules` and `coverage_examples` (review R4).
- First golden test card (T-006 security note): golden tests must fail, not skip, when `pdf/`
  is empty, CI must run `scripts/fixtures/fetch-sbc-fixtures.sh` (a new, hash-pinned CI
  download), and add the TM-17 guard that no PDF is tracked, matched case-insensitively
  (`git ls-files ':(icase)*.pdf'`), because macOS `core.ignorecase` hides mixed-case names
  such as `x.Pdf` that `.gitignore` misses on Linux (T-006 review N2).
  Also report a non-200 response from the fetch script clearly (`--write-out '%{http_code}'`):
  a 3xx now fails closed but shows up as a SHA-256 mismatch on an empty body (T-006 security N1).
- T-014 and T-015 (T-013 security S3, Low): Spring's default 400 for a malformed path value
  (for example `GET /api/v1/jobs/not-a-uuid`) is not a problem detail, echoes the path, and
  `DefaultHandlerExceptionResolver` logs a WARN with the client's value. Turn on MVC problem
  details, handle `MethodArgumentTypeMismatchException` without logging the value, cover it in
  `ErrorResponseTest` and `LogPrivacyTest`, and include `/api/v1/jobs/{id}` in the Host-check test.
- Second card that needs a `java.time.Clock` (T-013 review R4, Low): the app's only `Clock`
  bean is in `jobs.internal.JobsConfiguration`; move it to application-level configuration
  instead of defining a second one, which would fail startup.
- Extract card (T-013 round 2): the `JobHandler` runs on its own thread under the worker's
  5-minute limit (a call past it fails with `parse_timeout`, and at most 2 such calls may still
  be running before the worker stops claiming). It must enforce its own 30-second parse timeout
  and be safe to run concurrently with itself for the same document, because a call that
  ignores the interrupt can still be running (T-013 security S6).
- Delete-all card (T-013 security S7, Low): when `JobQueue.awaitIdle` is false, refuse the wipe
  (`409`) and tell the user to restart Cairn; never wipe while a handler call is live. Add a
  `DeleteAllSecurityTest` case with a live spinning handler (refused, and no rows written after
  a wipe), and add "a handler call still live at delete time" to TM-13.
- Pipeline status or UI card (T-013 security S7, Low): when the worker is at its stuck-call cap,
  show a "worker stalled, restart Cairn" state instead of leaving uploads silently `queued`, and
  have the stuck log line say "restart Cairn to recover" (counts only).
- Dockerfile and app-in-Compose card (T-013 review R10, Low): stopping the worker can take up to
  twice `cairn.jobs.stop-wait` (30 s by default), but Docker's default stop grace period is 10 s,
  so set `stop_grace_period` above that or lower `stop-wait`; otherwise a killed job waits out
  its 10-minute lease and is charged an attempt.
- Next card touching `JobWorker` (T-013 review R8, Low): count a handler call before `submit`
  (and give it back on cancel-before-start) so the stuck-call cap cannot be exceeded by one call
  in the window where a thread starts just as its time limit expires.
- Next card touching the test logging setup (T-015 reviews, Low): limit Jupiter extension
  autodetection to `app.cairn.LogPrivacyRunExtension` with
  `junit.jupiter.extensions.autodetection.include` and pin it in `BuildConfigurationTest`
  (security S6); implement `AutoCloseable` instead of the deprecated `CloseableResource` in
  `LogPrivacyRunExtension` (L1); fix the `LogPrivacyTest` Javadoc that names
  `LogPrivacyListener` (L2); import `java.util.Properties` in `JsonLogFormatTest` (L5). Output
  after the Jupiter engine ends (context shutdown) and before the first class is not scanned
  (L3, record in TM-08 if it starts carrying values). Watch the first CI run: the OS user name
  check could match a short CI user name such as `runner` (L4).
- Web and dashboard card (T-016 security S7, Low): TM-19 requires every browser asset to be
  served by the app; Swagger UI may need `data:` for img-src. Allow only that, never another
  host, and keep `ExternalAssetsSecurityTest`'s "no host but 'self'" invariant.
- Docs follow-up (T-016 reviews, Low): the build resolves JUnit 6, but `CLAUDE.md` and the
  design (lines ~199, 398, 401, 481, 483, 486) and `testing.md` still say JUnit 5. The README's
  data-folder sentence waits for the card that adds run steps.
- Extract cards (director, 2026-12-01): text extraction opens PDFs with PDFBox again, so it
  must run in the same isolated child JVM as the upload check (`IsolatedPageCounter` pattern,
  TM-01), never in the app's own heap; JBIG2 and JPX images must not be rendered, or must be
  budgeted (T-012 security notes).
- End-to-end test card (director, 2026-12-01): start the packaged jar and run the inspector
  child through `PropertiesLauncher` on one synthetic PDF, so the executable-jar launch path is
  tested, not only checked by hand (T-012 review R4).
- Docker card (T-012 security note): size the container memory as the app heap plus about
  300 MB RSS per live inspector child (2 by default), or the kernel kills the whole container.
- Flaky test fix card (T-012 review R3, testing.md): `JobWorkerPauseIT.awaitIdleReturnsTrueAtOnceWhenNothingRuns`
  (T-013) fails about 2.6% of runs because the worker is still polling; pause the worker and
  wait before asserting `awaitIdle(Duration.ZERO)`. If it fails in CI first, quarantine it with
  `@Disabled("flaky: T-017")` after the director agrees.
- Next card touching the PDF inspector (T-012 round 5 reviews, Low): bound
  `cairn.documents.parse-timeout` (for example 10 minutes) and make the child's deadline
  arithmetic saturating, so a huge setting cannot disable the watchdog (security S1); a
  `loader.properties` next to the executable jar is still unprobed. (The helper-JVM tests were
  made outcome-based in the T-012 follow-up.)
  `PdfInspectorTest.awaitCalls` claims to check that a count "stays"; make it
  `await().during(...)` or fix the comment (T-012 follow-up review R1, security S4, Low).
- Rule wording suggestion for the director (T-012 security S2, Low): the inspector rule in
  `security.md` could also name "the running JVM's classpath and validated configuration
  values" among the allowed command parts.
- From T-014 (security round 3 L1): add a RANDOM_PORT test that reads Tomcat's
  `Context.findFilterMaps()` and asserts `hostHeaderFilter` is the first REQUEST filter and that
  no `formContentFilter` or `hiddenHttpMethodFilter` is registered (TM-11).
- From T-014 (security S3), for the dashboard card: paths outside `/api` still accept the CSRF
  token from a `_csrf` form field; keep every state-changing endpoint under `/api/**`, or make
  CSRF header-only everywhere, with a CsrfSecurityTest case per dashboard form.
- From T-022 (reviews, Low): nothing checks that the server closes the connection after a
  421 instead of draining a huge body (a `server.tomcat.max-swallow-size: -1` change would only hold
  a worker thread; test `foreignHostPutConnectionIsClosedAfterTheRefusal`); add head-only foreign
  Host POST variants with multipart and JSON bodies; `RawHttp.parse("")` should fail with "no
  response" instead of an index error. (Replaces the T-014 byte-bound note; T-022 removed that
  test.)
- T-025 (approved 2026-12-03): `UploadLimitsSecurityTest` bomb spelling
  `SPACE_BEFORE_LINE_FEED` timed out once after 198 s under load (2026-12-03) although the parse
  limit is 30 s; give every request in the class a timeout, repeat the spelling under CPU
  oversubscription, record server-side time to answer, and decide whether the 30 s limit held.
- From T-017 (review R1): no test pins that `awaitIdle(Duration.ZERO)` returns false while a
  job is running (a mutation making a zero timeout return true leaves every jobs IT green). Add
  `awaitIdleWithZeroTimeoutReturnsFalseWhileAJobIsStillRunning` to `JobWorkerPauseIT`, ideally in
  the delete-everything card, which relies on it.
- Engine card (director, 2026-12-02, answers the T-006 R2 question above): when an SBC does not
  print `er_physician`, price it with the `er_facility` rule and label the result as an
  assumption, so the plan can still be ranked in the High scenario and with `--er`. Update the
  design's scenario and CLI lines in that card.
- Table-reading cards (director, 2026-12-02: no Tabula; read columns from PDFBox 3 text
  positions, optionally with ruling lines from a non-rendering `PDFGraphicsStreamEngine`; record
  it in an ADR and drop Tabula from `CLAUDE.md` and the design). Split into three cards, each
  run in the T-019 child: (1) sections and `not_an_sbc` by the design's 2-of-3 heading rule,
  with sections as vertical regions carried across pages; (2) services-table rows and columns on
  Kaiser, with a written row rule (what starts a row, what is a wrapped line), column bounds
  from header cell extents with a tolerance, and a defined failure for an unreadable layout;
  (3) page stitching and the Aetna and Premera fixtures, after T-021. The 2026-12-02 readiness
  review of the first draft (D1 to D17) lists the edge cases: centered and wrapped headers, one
  or three network columns, repeated medical-event cells and their bbox, `end_page` for split
  cells, global `row_idx`, footers, coverage examples printed side by side, pathological word
  lists, and assertions on (page, row label, column, text) tuples instead of bare text.
- Delete-everything card (T-019): also clear leftover `extract-*.part` files in the
  `cairn.extract.work-dir` folder, and call `RawCells.deleteAll()` (T-018).
- From T-020 (reviews, Low): in `FixturePdfNotTrackedSecurityTest`, exempt the backticked
  marker occurrence in `.claude/rules/security.md` instead of the whole path (S9, with
  `allowlistedRulesFileReplacedByAPdfIsCaught`); reject curl's `--follow` (curl 8.16+) in
  `redirectFlags` (S10); the CI fixture fetch has no retry (R4, accepted for now); the guard needs
  a `.git` checkout (S3, for the Docker card); the `jqwik-ban` job's `./mvnw test` has no fetch
  step, so T-019 and T-021 tests that need PDFs must handle it (S4).
- Grammar and golden decisions (director, 2026-12-02, from T-021): (a) spelling variants are the
  same forms: comma or semicolon, "doesn't" or "does not", "+" for plus, and "N% coinsurance
  after $X copay" as `copay_plus_coinsurance`; the parser card and the design's grammar table
  record them. (b) A multi-part cell card (T-024, to draft with the parser cards; widened by the
  director on 2026-12-03): prescriptions (retail price, coinsurance minimum and maximum), setting
  splits (outpatient for rehabilitation visits, office for mental health) and trailing waiver
  clauses, so the baby and fracture examples reconcile for all three golden SBCs; until it lands the diabetes coverage example is a
  documented gap for v0.1.0 and "Done means" says so. (c) Plan format v2 (T-023). Premera: a
  bare copay does not take the deductible when page 1 says copayments are exempt (2a); its
  open-ended coverage period waits for v2 (1a).
- Delete-everything card (T-018): `RawCells.deleteAll()` refuses an outer transaction and fails
  with a fixed "raw cells are busy" `RuntimeException` after 30 s; if the card must tell that case
  apart, add a public exception to `extract`'s root package with an ADR note.
- Cut list (director, 2026-12-03, after the velocity check): items 4 (Rule Watcher) and 5 (CLI
  `timeline`) are cut. `security.md` (outbound network) and `git-and-delivery.md` (weekly
  workflow) still describe the Rule Watcher for after v0.1.0; leave them. Bundle small cards that
  share a module (premiums with price assumptions, profile with the free-benefits checklist).
  Next checkpoint Mon 2026-12-07: if the engine and reconciliation are not merged, ask whether
  the plan diff or the OPT timeline moves to v0.1.1.
- Engine card (T-021 review R2, R4): Premera exempts copayments from the deductible, so for its
  "$150 copay/visit + 20% coinsurance" ER rule the deductible applies to the coinsurance part
  only (test `copayPlusCoinsuranceAppliesDeductibleToCoinsurancePartWhenPlanExemptsCopays`: unmet
  $1,250 deductible, $357.31 claim gives copay $150.00, deductible $207.31, coinsurance $0.00);
  and pharmacy rules use the `rx_deductible` when the plan prints one (test
  `rxRuleUsesRxDeductibleWhenPlanPrintsOne`: $300 brand claim gives a $250 deductible). Decide in
  the engine card whether this needs a v3 field or plan-level facts; do not guess.
- Reconciliation card (T-021 review R3): the reviewer's hand simulation of Aetna's baby and
  fracture examples does not match Aetna's printed Copayments and Deductibles even with every row
  parsed (baby copays $200 vs $10 printed; fracture deductible $100 vs $0, copays at least $225 vs
  $80). Test `aetnaFractureCoverageExampleMatchesPrintedFields` must settle it with the engine. Director
  (2026-12-03, R3a): keep Aetna; if the engine still mismatches, decide at the Dec 7 checkpoint
  between swapping the fixture and recording a documented cause.
- From T-019 (reviews, Low): delete `.pdfbox.cache` at startup in `ExtractWorkFolderCleaner`,
  because PDFBox never rebuilds a malformed cache and every later extraction that needs a system
  font would fail (test: plant a cache line with a non-hex weight, run the cleaner, extract the
  non-embedded TrueType PDF, expect cells); give a refusal caused by a foreign entry in the work
  folder (for example Finder's `.DS_Store`) its own fixed message ("must hold only Cairn's work
  files", no path); restore the exact single-cell assertion for the plain Flate image placement;
  add the four extra placements security probed (annotation appearance, shadings, JPX in a form,
  image inside BT/ET) to `ImageStreamNotDecodedTest`; vertical text gets a box in its own frame
  (for the table-reading card).
- Director decisions (2026-12-04 and 2026-12-05): D8a, when `er_physician` is priced with the
  `er_facility` rule, merge the substituted physician price into the facility event so the copay
  is charged once per visit (engine cards); non-SBC uploads, decision (a): create an extraction
  job only for `sbc` uploads and store the other kinds for manual entry (a small card; until it
  lands, dental, vision and brochure uploads fail as `not_an_sbc`); one commit per pull request,
  squash-merged, and the repository allows squash merges only (rule in `git-and-delivery.md`).
- From T-026 (reviews, Low): the wiring card logs only a parse result's kind and
  `UnparsedReason`, never the record (its `toString` prints the copay), with a `LogPrivacyTest`
  case; optionally move the parser's pathological-input cases into a `CostSharingParserSecurityTest`
  so the `*SecurityTest` sweep runs them.
- From T-027 (reviews, Low): pin that a rejected services heading never back-fills
  (`aRejectedServicesHeadingDoesNotRetagAnImportantQuestionsLine`) and that a line matching two
  rules takes the first rule's section and counts for both; comment the renamed 50-characters
  scan-boundary test; run the linear-time test with lines near the 2,000-character cap. For
  T-028: `raw_cell.section` is chosen by the document itself and is never a trust signal.
- After v0.1.0 (director, 2026-12-01): upgrade Spring Boot 4.1.3 to 4.2.x and Spring Modulith
  2.1.3 to 2.2.x together in one card (Modulith 2.2 is built against Boot 4.2), with full
  review and an ADR 0005 and `CLAUDE.md` update (Dependabot #25 and #23 closed); upgrade the
  Maven wrapper's Maven to 3.10.x in a card that checks the checksum against Apache's published
  SHA-512 and updates the pinned hash in `BuildGuard` (Dependabot #22 closed).
- Rules loader card (T-007 security review, proposed TM-09a): parse rules YAML safely into typed
  records (SafeConstructor or Jackson YAML, no tags, no aliases, code-point limit, unknown
  fields rejected); amounts must be quoted strings parsed to `BigDecimal`; dates as `LocalDate`;
  every claim category must be in `category_mapping`; `service` is null only when `status` is
  `excluded`; each scenario's line sum must equal `total_allowed_published`; each scenario must
  carry `source_sha256`, `source_revision`, `effective_from` and `verified_on`. Add
  `RuleDataLoaderSecurityTest` with one failing fixture per rule. The Rule Watcher compares
  `source_sha256` with the live file.
- Any card that adds a second Enforcer rule: add guard tests for `skipRules` and
  `enforcer.skipRules` in the pom and `.mvn` files (T-009 review R9).
- README Privacy connection sentence: update it if the email stretch (Mailpit SMTP) ships, and
  keep Chart.js and Swagger UI assets bundled locally, never from a CDN (T-008 security S1).
- T-032 security Lows: (S1) `UploadLimitsSecurityTest` sends only kind `sbc`; add a fake PDF
  (415) and a 51-page PDF (422) for `dental`, `vision` and `brochure`. (S2) The re-extract card
  must refuse non-SBC documents (endpoint or handler) with a test. (S3) Old failed `not_an_sbc`
  jobs on non-SBC files stay until delete-everything; no action.
- Text stripper form re-parsing (T-028a security S1, orchestrator decision): a large form drawn
  many times is re-parsed on every `Do` by `TextLineStripper` with no cap, so such a file only
  stops at the child's 30 s limit (`parse_timeout`). Card to draft: a per-page form-draw or
  decoded-bytes budget for the text stripper, with a fallback that keeps today's output.
- Engine card (T-030), from T-029 security S4: plan amounts are bounded per value only; bound
  event counts and price assumptions, or treat a `Money` overflow as "estimate incomplete", with
  a test at maximum counts and prices.
- T-028b, from T-028a review: a painted clipping path (`W f`) emits no shape; Type3 glyphs are
  not collected; any content-stream operator error makes the page `Failed` (falls back). All
  recorded in the T-028b card.
- Normalize card (T-028b security S1 and R1, orchestrator decision 2026-12-16): quarantine a
  services page whose network column titles are missing, duplicated or ambiguous (two network
  names in one title cell, "In-Network" and "Out-of-Network" in one cell, or a title missing from
  a network column), with a test for each; the title row may carry a heading across the network
  columns ("What You Will Pay"), which is not a network name.
- Normalize and review-screen cards (TM-01 accepted risk, T-028b): show each value's source cell
  (page, row, column) so a value under the wrong network can be seen and corrected.
- T-031 (director decision c, 2026-12-16): the engine accepts counts 0 to 2,001; profile, web and
  CLI cards cap a user-entered count at 1,000 and reject more with a 400 or a CLI usage error.
- Comparisons API card (T-031a security S3): an estimate can hold up to 62,031 lines per plan per
  scenario; group lines by service or page them in responses, bound the plans per comparison, and
  add a response-size test.
- Profile, web and CLI cards (T-030 review R5, security L2): reject `er_physician` above
  `er_facility` with a 400 or a CLI usage error before the engine, for every plan.
- Common card (T-030 security L3): `Money` keeps a caller's `BigDecimal` subclass when the scale
  is already 2; copy it to a plain `BigDecimal` before the checks, as `Checks.rate` does, with a
  `MoneyTest` case.
- Reconciliation card (T-030 review R8): pin that `Breakdown.toString` prints no excluded-event
  count; reconciliation merges same-visit CMS claim lines before calling `CostCalculator.run`.
- Rules card (T-030): move engine step 1's source ("in-network preventive care has no cost
  sharing") from an assumption into versioned rule data with a `source_url`.

## Cut list (first to go)

1. Ask Cairn
2. Red-flag scanner
3. Dental and vision parsing (keep manual entry)
4. Rule Watcher (keep `verified_on` review flags)
5. CLI `timeline` command
6. Plan diff, "What changed since last year" (cut 2026-12-16, director; v0.1.1)

Removed from v1 already: Redis cache (ADR 0001). Email reminders are a stretch goal.

Never cut: tests, CI, provenance links, review screen, privacy rules, quality and security
gates, disclaimer.
