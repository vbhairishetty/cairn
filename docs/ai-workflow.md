# How Cairn was built with AI agents

This is the honest record of how each part of Cairn was designed, built and verified by a
team of Claude Code agents directed by a human. It records what worked, what reviewers
caught, and what was rejected. Entries are added by `/ai-log` after each merge and are never
rewritten except to correct a factual error.

## The team

| Role | Agent | Model |
| --- | --- | --- |
| Director | Human | - |
| Orchestrator (staff engineer) | Main Claude Code session | as configured |
| Senior implementer | `sde2-implementer` | Opus |
| Implementer | `sde1-implementer` | Sonnet |
| Junior implementer | `junior-implementer` | Haiku |
| Independent reviewer | `independent-reviewer` | Opus |
| Security reviewer | `security-reviewer` | Opus |
| Design reviewer | `design-reviewer` | Sonnet |

## Totals

| Measure | Count |
| --- | --- |
| Tasks merged | 34 |
| Review rounds (total) | 91 |
| Reviewer findings (High / Medium / Low) | 7 / 65 / 222 |
| Security findings (High / Medium / Low) | 2 / 23 / 139 |
| Agent outputs rejected by the orchestrator | 1 |
| CI failures after local gates passed | 5 |

## Design reviews

<!-- /design-review adds entries here -->

### 2026-11-19: `docs/designs/cairn.md` (v1 design)

- **Method:** the EGM plugin is not installed, so `/design-review` ran fresh `design-reviewer`
  agents: comprehension, adversarial and readiness in parallel (round 1), then readiness
  alone after each round of edits (rounds 2 and 3).
- **Round 1:** NO-GO from all three. After merging duplicates there were 16 findings (R1 to
  R16, 6 High). Key gaps: the engine formula contradicted step 6 (it capped "not covered"
  costs); reconciliation was undefined (whose prices?); there was no table ownership; the
  compose ports would be exposed on the LAN; there was no Host-header defense; and SMTP
  "exactly once" was impossible.
- **Director decisions:** reminders at least once (email is a stretch goal only); free
  benefits filtered by age band with no sex field; Redis cut now (ADR 0001); `.ics` is the only
  v1 reminder channel; finish the review today.
- **Orchestrator findings beyond the reviewers:** the design conflicted with the repo rules
  (`api` module, coverage list, branch names, engine reading the database). Three module
  dependency gaps needed ADRs: `profile` ownership (0002), jobs calling extract (0003), and
  engine needing reference data for reconciliation, which also moved reconciliation from
  `validate` to `engine` to avoid a cycle (0004).
- **Round 2:** NO-GO, 22 findings (7 High). The main fixes: the pipeline became synchronous
  listeners inside the job transaction, so "job done" means the plan exists; quarantine and
  review merged into `review_item`; `SourceRef` gained kinds for user-entered and assumed
  values; delete-all separates user data from reference data; and shared enums moved to
  `common`.
- **Round 3:** GO, 22 findings (0 High, 14 Medium, 8 Low). D20 and D21 were fixed at once;
  the rest are carried into the task cards for the day they affect.
- **Process note:** in rounds 2 and 3 the orchestrator told the reviewer that per-task detail
  belongs in task cards, and in round 3 that High means "forces incompatible guesses". That
  calibration shaped the GO verdict.
- **Director approval (same day):** design approved; ADRs 0001 to 0004 accepted;
  iCal4j, springdoc-openapi and Spring Security added to the stack. The director changed one
  default: plans with unconfirmed low-confidence values are flagged "needs review" and never
  ranked best, the same as incomplete plans. Reconciliation stays strict, with escalation in
  T-007. The director accepted the OPT persona rewording, but noted that the orchestrator
  changed product wording without asking first; future scope or wording changes go to the
  director before they are made.
- **Rejected:** none of the reviewer findings were rejected. Some were narrowed: the request
  for full signatures and DDL in the design was answered with the contracts other modules
  depend on, leaving the rest to task cards.

## Task log

<!-- /ai-log appends entries here, newest last -->

### T-001: Create the Maven project skeleton with build gates (2026-11-20)
- Pull request: https://github.com/vbhairishetty/cairn/pull/2
- Implementer: junior-implementer (Haiku); rounds: 2
- Reviewer findings: 1 Medium, 5 Low. Most important: R1 [Medium], the JaCoCo agent was never
  attached to Failsafe (`failsafeArgLine` was read but never set), so integration-test
  coverage would have been silently dropped from T-003 on. It was fixed with `propertyName`,
  late replacement and a merged exec file, and proved with a probe class covered only by an
  `*IT`.
- Security findings: 3 Low. Most important: S1, the jqwik 1.10.2 test library prints a message
  addressed to AI agents in every test run. No agent acted on it. It led to new threat TM-14
  (text in tool output that tries to instruct agents), and keeping jqwik is an open director
  decision. S2 (more env-file patterns in `.gitignore`) was fixed. S3 (checksum and zip from
  the same server) was accepted.
- Rejected: nothing from the agents. Three errors were in the orchestrator's own card: the
  `"a" == s` example only warns by default; it said to read a `.sha256` file that Maven
  Central does not publish; and criterion numbers went stale after renumbering (R5).
- CI: none yet (T-004). All gates were run locally by the implementer, both reviewers and the
  orchestrator.
- Director decisions: move from Spring Boot 3.5 (out of OSS support since Jun 30, 2026) to
  4.1.3 with Modulith 2.1.3 (ADR 0005; the Modulith docs matrix was stale, so compatibility
  was confirmed from the published POMs); make `ReferenceEquality` and `BigDecimalEquals`
  errors; take the wrapper SHA-256 from a zip verified against the published SHA-512; run the
  gates as `clean verify` because JaCoCo appends to its exec files; keep agent notes out of
  git.
- Interview note: "The reviewer proved with one probe class that integration coverage was
  never being recorded. The build looked green, but it would have undercounted every
  repository test added later."

### T-008: Add the README and the Apache-2.0 license (2026-11-20)
- Pull request: https://github.com/vbhairishetty/cairn/pull/3
- Implementer: junior-implementer (Haiku); rounds: 2
- Reviewer findings: 1 Medium, 9 Low. Most important: R1 [Medium], the README promised that
  "every number will link to the line in the PDF", but the design's sources include values the
  user enters, labeled price assumptions and computed totals. The sentence now names all of
  them. The reviewer also found that CLAUDE.md rule 5 had the same overstatement; the director
  had it reworded in T-009.
- Security findings: 3 Low. Most important: S2, the Privacy section did not say that uploaded
  PDFs and their extracted text are stored locally until deleted; a sentence was added. S1
  (keep the connection wording in sync as features land) was recorded in TASKS.md. S3
  (personal email in public commit metadata) led the director to switch to the GitHub no-reply
  address.
- Rejected: one implementer claim. It reported that CLAUDE.md still said "Spring Boot 3" and
  listed Redis. The orchestrator checked the file on disk and found this false (it already
  said Spring Boot 4.1 and no Redis); the agent had relied on an outdated copy.
- CI: none yet (T-004). Gates were run locally by the implementer, the reviewer and the
  orchestrator.
- Director decisions: Apache-2.0 license; no personal origin story in the public README; an
  honest "in development" status with only working build steps.
- Interview note: "The reviewer caught the README promising more provenance than the design
  delivers, and the same overstatement turned up in the project's own rules."

### T-009: Remove jqwik, ban it in the build, and reword rule 5 (2026-11-21)
- Pull request: https://github.com/vbhairishetty/cairn/pull/4
- Implementer: sde1-implementer (Sonnet); rounds: 8. The task loop's limit is 3; the director
  approved each extension.
- Reviewer findings: 6 Medium, 23 Low, across three independent reviewers (one restarted with
  the session). Most important: the guard tests kept passing while the ban was disabled. In
  turn the reviewers found skip or fail settings, WARN level, an includes allow-list, profiles,
  property-valued settings, a split execution, `.mvn/jvm.config` skips, jqwik on the Surefire
  classpath, a local parent pom, `.mvn/maven.config` redirects and interpolated plugin keys.
  Rounds 1 to 4 added one check per bypass. After the security review failed, round 5 replaced
  that blocklist with an allowlist: the Enforcer block must match one approved shape, and
  everything else that could reach a classpath is rejected. The test cases became anchored
  edits of the live build files instead of 24 committed pom copies.
- Security findings: 3 Medium, 4 Low, over three security reviews (FAIL, FAIL, PASS).
  - Most important: the guard only read `/project/build/plugins`, so `pluginManagement` or
    plugin-level settings turned the ban off.
  - Test-only system properties could point the guards at a decoy pom from a committed
    `.mvn/maven.config`.
  - Both were fixed. Four Low gaps remain, recorded in TM-14, for the T-004 CI check.
- Rejected: one implementer proposal. It asked to exempt the `enforcer.version` property from
  the property rule; the orchestrator inlined the version instead, so the allowlist has no
  exceptions. Also recorded: an implementer once discarded its own uncommitted pom edits with
  `git checkout` and restored them from a backup; later prompts forbade that command on
  uncommitted work. A reviewer probe left a fake artifact in the shared Maven cache, which made
  a later probe pass for the wrong reason. The director approved deleting it, and probes moved
  to an isolated local repository.
- CI: none yet (T-004). Gates were run locally by the implementer, every reviewer and the
  orchestrator.
- Director decisions:
  - remove jqwik rather than keep or silence it (ADR 0006)
  - reword CLAUDE.md rule 5 to the design's four kinds of source
  - ban with Maven Enforcer now; the Dependabot ignore rule goes to T-004
  - extend past the round limit several times; approve the allowlist redesign
  - delete the stray probe artifact
  - open the pull request only after security passes
- Interview note: "Reviewers found more than a dozen ways to switch off a one-line build
  ban, and the fix that ended it was to stop listing bad configurations and allow only the one
  good one, with the real proof being a CI job that tries to add the banned library."

### T-007: Find, cite and record the CMS coverage-example claims (2026-11-23)
- Pull request: https://github.com/vbhairishetty/cairn/pull/6
- Implementer: orchestrator (research and data work; a general-purpose research agent found the
  sources); rounds: 4
- Reviewer findings: 7 Medium, 10 Low.
  - Most important (R1): the orchestrator's reason text said the bundled obstetric fee was
    billed at delivery. The CMS guide dates it at the first prenatal visit. The director had
    already decided a mapping on that wrong premise; the mapping was reopened and re-decided.
  - The other Mediums were design gaps in reconciliation: per-field rows, a half-up tie rule,
    the copay-to-deductible split, and a tolerance that could never pass because a $50 limit
    cannot absorb a $100 rounding step. The reviewer rebuilt all 165 claim lines from CMS
    with its own parser.
- Security findings: 2 Low. Each guide is now pinned by SHA-256 and revision in the data, and
  provenance fields are repeated per scenario. Safe-loading rules for the future loader
  (proposed TM-09a) are recorded in TASKS.md.
- Rejected: nothing from agents. Recorded errors by the orchestrator:
  - the wrong obstetric date
  - an unsourced "generic insulin glargine exists"
  - an overstated "13 categories" count
  - a mapping (cast supplies) marked clean when it was not
  - a rounding-edge list that contradicted the tolerance
- CI: none yet (T-004). Gates were run locally.
- Director decisions:
  - store no CPT codes or AMA descriptors
  - reconcile after CMS rounding and caps, comparing every printed field
  - the category mappings, including two re-decisions after the corrected facts
  - derived rows inherit `near_match`
  - SBC fixtures are not committed, only URL, hash and a download script
  - the first golden SBC is the City of Seattle Kaiser HMO
- Interview note: "The reviewer re-derived every claim line from the government source and
  caught that I had fed the director a wrong date; we fixed the data and the decision, and
  wrote down both."

### T-004: Add CI, CodeQL, dependency review, Dependabot and the jqwik behavioral check (2026-11-24)
- Pull request: https://github.com/vbhairishetty/cairn/pull/7
- Implementer: sde1-implementer (Sonnet); rounds: 3
- Reviewer findings: 4 Medium, 8 Low.
  - Most important: each round found a new way to make both CI jobs green while jqwik ran:
    - round 1: an export-ignored `.mvn/maven.config` skip missing from the `git archive` copy,
      plus output redirected to report files;
    - round 2: Surefire method filters plus an extra test execution with jqwik on its
      classpath and hidden reports.
  - Round 3 replaced pom-shape checks with one that does not depend on the pom: the build with
    jqwik added gets its own local repository, and a normal test run must leave no `net/jqwik`
    in the shared one.
  - Three deliberate-edit bypasses remain as Low, listed in TM-14.
- Security findings: 1 Medium, 3 Low. Most important (S1): the pinned `setup-java` action
  exports `MAVEN_ARGS=-ntp`, so the script's refusal of any `MAVEN_ARGS` in CI would have
  failed `jqwik-ban` on every run. No local run could show it. The fix was
  `show-download-progress: true`. Also fixed: every push to `main` keeps its own CI result, and
  Dependabot waits 7 days after a release.
- Rejected: nothing from agents. The orchestrator found and fixed its own T-009 bug: the
  `.gitattributes` line `mvnw.cmd text eol=crlf` made every fresh clone show `mvnw.cmd` as
  modified.
- CI: two red runs after local gates passed.
  - On the PR, `dependency-review` returned "Forbidden" because the repository's Dependency
    graph was off. The director enabled it.
  - On `main` after the merge, `build` failed before Maven started, because the wrapper could
    not download Maven from Maven Central once. A re-run passed. Caching the Maven download is
    proposed as a follow-up.
  - Negative proof: a temporary commit removing the ban turned `build` and `jqwik-ban` red
    (run 45295130586), then was reverted.
- Director decisions:
  - approve pushing workflow files once security passed
  - enable the Dependency graph and Dependabot alerts
  - first Dependabot PRs: review #9 (compiler plugin) and close #8 (Maven 3.10 upgrade
    deferred, because the wrapper hash pin needs a deliberate task)
- Interview note: "Every local check passed, and the security reviewer still found that a
  pinned GitHub action set an environment variable that would have failed our check on every
  CI run."

### T-010: Retry the Maven wrapper download in CI (2026-11-25)
- Pull request: https://github.com/vbhairishetty/cairn/pull/11 (merged through #12)
- Implementer: sde1-implementer (Sonnet); rounds: 3
- Reviewer findings: 1 High, 8 Low.
  - Most important (High): the orchestrator's card said the Maven download was not cached
    between CI runs. The pinned `setup-java` with `cache: maven` also caches
    `~/.m2/wrapper/dists`, and the wrapper runs that copy without re-checking its checksum.
  - The security reviewer found the same thing independently. The director decided to delete
    the cached copy before every download, and to record cached dependency jars as an
    accepted risk (new TM-15).
- Security findings: 1 Medium (the same false premise), 5 Low: a retry could hide a checksum
  mismatch, the CI log could not prove a fresh download, and the card wording was stale.
- Rejected: nothing from agents. The orchestrator's own card premise was wrong; it was
  corrected in the card with a dated note.
- CI: one red run after local gates passed. On the green PR, one `jqwik-ban` run failed all
  three download attempts within 30 seconds, while other jobs in the same run downloaded
  Maven. A re-run passed. The director approved widening the retry to five attempts over
  about four minutes, with the wrapper in verbose mode so the real error reaches the log.
- Director decisions:
  - retry rather than cache
  - delete the cached Maven before each download
  - accept the dependency-jar cache risk (TM-15)
  - widen the backoff after the CI-only failure
- Interview note: "Two reviewers independently caught that my own task card had the caching
  behavior of a pinned GitHub action wrong, which would have left an unverified build tool in
  every CI run."

### T-002: Create the module root packages and the Modularity test (2026-11-25)
- Pull request: https://github.com/vbhairishetty/cairn/pull/13
- Implementer: sde1-implementer (Sonnet); rounds: 5 (the director approved rounds 4 and 5)
- Reviewer findings: 4 Medium, 3 Low.
  - Most important: Spring Modulith's `verify()` only checks code against whatever the
    annotations declare, so the boundary could be switched off in the same change as the
    violation.
  - Each round found another one-line escape that kept the build green:
    - a widened or deleted `allowedDependencies`;
    - `type = OPEN`;
    - `@Modulithic(sharedModules)`;
    - the composed `@Modulith` annotation carrying the same setting.
  - The final fix asserts what Modulith actually computes (`getSharedModules()` empty) plus a
    merged-annotation lookup, alongside a table test that pins every module's dependencies and
    CLOSED type.
- Security findings: 4 Low. Public APIs should return IDs, not paths or raw text; changes to
  `package-info.java` need an ADR; the root package should hold only `CairnApplication`; and
  the indirect `@Modulithic` gap, later fixed. The first three are recorded in TASKS.md for
  the first feature cards.
- Rejected: nothing from agents. Two reviewers disagreed on whether `sharedModules` affects
  dependency rules; the orchestrator followed the reviewer whose probe showed it does.
- CI: green on the first run.
- Director decisions:
  - `web` and `cli` may use any module except each other (card and architecture rules updated)
  - two extra rounds to close the shared-modules escapes
- Interview note: "The reviewer kept proving that a one-line annotation could quietly switch
  off a module boundary, and the fix that ended it was to test what the framework computes
  rather than how the annotations are written."

### T-003: Add Docker Compose Postgres, Flyway and the first migration (2026-11-25)
- Pull request: https://github.com/vbhairishetty/cairn/pull/14
- Implementer: sde1-implementer (Sonnet); rounds: 3
- Reviewer findings: 3 Medium, 11 Low.
  - Most important: the TM-07 port check only read `ports` in `docker-compose.yml`, so
    `network_mode: host` (later also written as `${NET:-host}`) exposed a service while the
    test stayed green.
  - Flyway put its history table in the `documents` schema; the orchestrator moved it to a
    dedicated `flyway` schema so a delete-all of module data cannot wipe it.
  - Negative tests restated the rule instead of calling it, so a weakened rule passed; all
    cases now go through one shared check, and the `contains` mutant is killed.
- Security findings: 1 Medium, 7 Low.
  - S1 (Medium): Compose auto-loads `compose.yaml`, override files, `include` and `extends`,
    none of which the guard read. Fixed.
  - The example password `change-me` would have passed Compose's required-variable check;
    the director chose an empty value with a test. The image is pinned by digest (director).
  - Deferred to later cards in TASKS.md: a non-superuser app role (S4), no password in
    `CAIRN_DB_URL` (S5), the `KEY: value` env form (S8).
- Rejected: nothing from agents. One test (`EnvExampleTest`) had no red-first evidence; the
  reviewer supplied it with a mutant.
- CI: the tests passed on every run, but `build` and `codeql` failed four times before Maven
  started because Maven Central returned 429 Too Many Requests to the wrapper download for
  the whole retry window. Re-runs passed once the limit cleared. T-011 removes the per-job
  download.
- Director decisions: empty `CAIRN_DB_PASSWORD` in `.env.example`; tag-and-digest image pin;
  wait and re-run rather than retry into the rate limit; write T-011.
- Interview note: "Every round the reviewers found another way Docker Compose could expose
  the database without touching the file the test read, so the guard ended up rejecting
  anything it could not prove safe."

### T-011: Reuse a verified Maven distribution in CI (2026-11-26)
- Pull request: https://github.com/vbhairishetty/cairn/pull/15
- Implementer: sde1-implementer (Sonnet); rounds: 3
- Most important finding (implementer, round 1): the card assumed the zip could ride
  setup-java's Maven cache. setup-java saves only on a key miss, and `main` already held the
  current key, so the zip would never have been saved until `pom.xml` changed. The
  implementer proved this from the setup-java source at the pinned SHA and `gh cache list`.
  The director approved one new action, `actions/cache` v5.1.0 pinned by SHA, for the zip
  only.
- Reviewer findings: 5 Low (an override comment that pointed at a setting no workflow uses,
  save-only-on-success, a missing recovery note, a misleading shim error, out-of-scope
  close-out docs on the branch). Probes ran on macOS and Debian.
- Security findings: 5 Low.
  - S1: cache restores untar with `-P`, so a poisoned entry is not confined to its path and
    could overwrite workspace files before the hash check. The orchestrator had told the
    director a poisoned cache "can't do harm"; that was corrected, and TM-15 now rests on
    "only merged code on `main` writes main-scope caches".
  - The stub test is now committed (`scripts/ci/test-maven-download-with-retry.sh`, 48
    checks); the URL check rejects `%`, `?`, `#` and `@`.
  - Deferred in TASKS.md: unset the wrapper credential variables in the test (S5), and an
    optional restore/save split (review R2).
- Rejected: nothing from agents.
- CI: green on the first run. Criterion 6: runs 45747443591 and 45747443749, attempt 1
  downloaded and saved the zip, attempt 2 used the verified cache in all three Maven jobs.
- Director decisions: write T-011; add `actions/cache`; push the workflow change once
  security passed.
- Interview note: "The fix for a rate limit turned out to be a cache question, and the
  implementer caught that the obvious cache would never have saved anything, by reading the
  action's source instead of trusting the card."

### T-005: Add the Money and SourceRef value types (2026-11-30)
- Pull request: https://github.com/vbhairishetty/cairn/pull/16
- Implementer: sde2-implementer (Opus); rounds: 2
- Most important finding (independent reviewer R1 and security S1, found separately, both
  Medium): `Money` checked its range only after `setScale` and `multiply`, so one extreme
  number (`1E+100000000`, a 5-million-digit string, a rate of `1E-100000000`) took from seconds
  to over a minute of CPU before it was rejected. Bounds on scale, integer digits, rate size
  and text length now run first; `MoneyLimitsSecurityTest` (22 cases, 200 ms each) and the new
  TM-16 cover it.
- Reviewer findings: 1 Medium, 5 Low (a wrong generator comment, a vague assertion, a design
  note on rounding negatives, a wrong zero-exponent boundary in the orchestrator's TASKS.md
  note, `precision()` cost on huge unscaled values).
- Security findings: 1 Medium, 3 Low (deep `Computed` nesting, record `toString` in logs,
  `precision()` cost); all recorded in TASKS.md for later cards.
- Rejected: nothing from agents. The orchestrator's own TASKS.md note had two wrong cut-offs
  (`0E+11` for amounts, `0E+5` for rates); the reviewer caught the first and a jshell probe
  the second.
- Rules conflict: `.claude/rules/java-coding.md` said HALF_EVEN while the design, the card and
  the CMS rounding all say half up. The implementer followed the design and escalated; the
  director chose the new wording, with "(per event, design section 6)" added at the
  orchestrator's suggestion.
- CI: green on the first run, with the Maven distribution from the T-011 cache.
- Interview note: "Two reviewers found the same slow-input bug on their own, which made the
  fix an easy call: check the size of a number before doing arithmetic with it."

### T-006: Add the first public SBC fixture, its golden JSON and the plan schema (2026-11-30)
- Pull request: https://github.com/vbhairishetty/cairn/pull/17
- Implementer: the orchestrator (card `agent: orchestrator`); rounds: 2
- Method: no PDF renderer was installed, so the orchestrator rendered the pages and extracted
  text with Apache PDFBox 3.0.5 from a throwaway Maven repository (jar SHA-1 checked against
  Maven Central), transcribed the table from the page images into a generator, and checked all
  130 `source.text` values against the PDF text mechanically. The schema was checked with
  `jsonschema` 4.23.0 in a throwaway virtualenv, with deliberately broken copies.
- Director decisions: bare copays ("$15 / visit") are `copay` with `deductible_applies = true`;
  a single "Emergency room care" row maps to `er_facility`; the director spot-checked five
  values (all matched).
- Reviewer findings: 2 Medium, 11 Low.
  - R1: the fetch script silently skipped a last `MANIFEST` line with no trailing newline and
    still exited 0. Fixed, and an empty manifest now fails.
  - R2: the director's single-ER-row mapping conflicts with the design's High scenario and
    `--er`, which add `er_physician` events; under the missing-rule rule such plans could never
    be ranked. Recorded in TASKS.md for a director decision before the engine card.
  - Lows: negative money accepted, dates unchecked with format checking off, `plan_type`
    "other" not in the design, the "60- day" hyphenation rule unstated, and notes for the
    parser, normalize, engine and validator cards.
- Security findings: 6 Low (curlrc and cross-host redirects, PDFs outside `pdf/` not ignored,
  a resolvable schema `$id`, a misleading 3xx message, mixed-case PDF names on Linux). New
  TM-17, partly tested; the automated guard is planned for the first golden test card.
- Rejected: nothing. Docker was down during round 1 (Colima stopped, Docker Desktop paused);
  the director unpaused it before the full gates ran.
- CI: green on the first run, with Maven from the T-011 cache.
- Process: the in-review status was committed before the pull request, so the merge contained
  every commit (it had missed the last one on T-011 and T-005).
- Interview note: "The golden file is the answer key the parser will be graded against, so
  every value carries the exact PDF text it came from, and anything the grammar could not read
  stayed unparsed instead of being guessed."

### T-013: Add the job queue and worker with SKIP LOCKED, leases and retries (2026-11-30)
- Pull request: https://github.com/vbhairishetty/cairn/pull/18
- Implementer: sde2-implementer (Opus); rounds: 3 (the round limit, reached with a clean pass)
- Most important finding (reviewer R1, High; security S1, Medium; both reproduced it): the
  worker caught only `RuntimeException`, so a `StackOverflowError` from a crafted PDF silently
  cancelled the scheduler, left the claimed job `running` forever and stopped all extraction
  until a restart. Fixed by containing every `Throwable` at the handler and poll boundaries.
- Orchestrator decision that caused new findings: in round 2 the orchestrator added a
  per-call time limit (security S2). Cancelling with an interrupt left threads that ignore
  interrupts running, so a hostile document could pile up threads without bound (S4, R7) and
  `awaitIdle` reported idle while they still ran, which a later delete-all would trust (S5).
  Round 3 counts live calls, pauses the worker at 2 stuck calls, fails a timed-out call with
  non-retryable `parse_timeout`, and makes `awaitIdle` wait for live calls.
- Reviewer findings: 1 High, 2 Medium, 7 Low. R2: nothing pinned `SKIP LOCKED` (plain
  `FOR UPDATE` passed the race test); a held-lock test now does. R6: stopping the app cost every
  queued job an attempt without running it; the running job is now released with its attempt
  refunded. Lows include the `JobHandler` names (director aligned the design and ADR 0003 to the
  code), the `Clock` bean location, enqueue's vanished-row case, and notes for later cards.
- Security findings: 3 Medium, 4 Low (framework error pages echoing input, the overlap wording,
  restart-only recovery for stuck calls). New TM-18, tested.
- Rejected: nothing wholesale. The implementer's round-1 claim that `JobClaimIT` failed without
  `SKIP LOCKED` held only with the whole lock clause removed; the reviewer caught it and the
  implementer corrected the report.
- CI: green on the first run.
- Defaults chosen by the orchestrator (all configurable): 1 s poll, 5-minute handler limit,
  2 stuck calls, 30 s stop wait.
- Interview note: "Every fix to the worker changed its failure modes, so each round had to be
  proven with a probe of the real scheduler, not just a unit test."

### T-015: Add JSON logs with scrubbing and the log-privacy test (2026-11-30)
- Pull request: https://github.com/vbhairishetty/cairn/pull/19
- Implementer: sde1-implementer (Sonnet), in its own git worktree while T-012 ran in the main
  checkout; rounds: 2
- Most important finding (reviewer R1, High; security S1, Medium; found separately): the
  scrubber only ran on String values, so a `Money` logged as a key-value pair, the style the
  rules require, was written unscrubbed. Fixed and tested through the real encoder.
- Reviewer findings: 1 High, 4 Medium, 8 Low. R2: the log scan covered only its own class; it
  now scans the whole test run in both Surefire and Failsafe, proven with throwaway leaks.
  R3: only one of three silenced Spring resolvers was needed. R4 and R5 became director
  decisions: `java-coding.md` now requires quoting free text in logs, and `architecture.md`
  allows the `LogContext` helper in `common`.
- Security findings: 1 Medium, 5 Low (file appenders unscrubbed, dollar-sign lookalikes, the
  startup line printing the OS user and folder, extension autodetection scope).
- The whole-run scan found a real leak on its first run: Testcontainers wrote the Docker socket
  path under the home directory. Those two loggers are now quiet in tests.
- Rejected: nothing. CI: green on the first run.
- Interview note: "The privacy test only became trustworthy once it watched every test's
  output, and the first thing it caught was a log line nobody had looked at."

### T-016: Replace the README and remove the Ollama exception from v0.1.0 (2026-11-30)
- Pull request: https://github.com/vbhairishetty/cairn/pull/20
- Implementer: the orchestrator (docs only), in a separate worktree; rounds: 2
- The director supplied the new README. Before any edit the orchestrator checked every claim
  against the design and the merged code, the two cited statistics against their pages, every
  link, and rendered the Mermaid diagram locally with mermaid 11.4.1 (no README text sent out).
  Five claims were not true today; the director chose the fixes.
- Reviewer findings: 1 Medium (the stack said JUnit 5; the build resolves JUnit 6), 7 Low.
- Security findings: 1 Medium, 7 Low. S1: the "no network connections" promise had no rule
  stopping a future dashboard from loading CDN scripts; it is now a rule plus TM-19 (planned).
  Others: calendar sync, build-time downloads, delete-all scope and backups, the cut Ask Cairn
  threat still marked planned, and a primary legal source (Pub. L. 119-21, section 71301,
  verified from the public-law PDF) for the F-1 subsidy claim.
- Orchestrator error: the README run-step sentence approved for T-012 assumed a step the README
  did not have; the director chose to wait for real run steps.
- Rejected: nothing. CI: green on the first run.
- Interview note: "A privacy promise is only as good as the rule that enforces it, so every
  sentence in the README had to point at something in the design or the code."

### T-012: Add the upload endpoint with limits, generated storage and SHA-256 dedupe (2026-12-01)
- Pull request: https://github.com/vbhairishetty/cairn/pull/26, plus the follow-up test-timing
  fix on `fix/T-012-test-timing`
- Implementer: sde2-implementer (Opus); rounds: 5 (rounds 4 and 5 approved by the director past
  the round limit)
- Most important finding (security S1 in rounds 2 and 3, reviewer H1 in round 3): a 9.7 MB PDF
  whose object stream inflates to gigabytes exhausted the app's heap while PDFBox opened it,
  stalling the whole JVM. A syntax-based decode budget (round 3) was bypassed by both reviewers
  with one-byte spellings (a space after `stream`, a comment before it). The director then chose
  to run PDFBox only in a child JVM with a 256 MB heap, an empty environment except the locale,
  and its own deadline; the decode budget stays as a fast first filter.
- Reviewer findings: 1 High, 5 Medium, 22 Low. Others: filter-chain errors were not problem
  details, a truncated multipart body was a 500, the duplicate-key race was not tested
  deterministically, and the reviewer's own startup-cleanup suggestion would have deleted every
  stored PDF on a wrong database (the director agreed to keep orphans).
- Security findings: 2 High, 4 Medium, 10 Low (the two Highs are distinct: the round-2 heap
  exhaustion, and the round-3 bypass of the new decode budget). Others: uncapped parser threads,
  the cleaner following a symlinked folder, and the child heap cap depending on one untested
  line (an inherited `_JAVA_OPTIONS` raised it to 6 GB).
- Director decisions: problem codes (`csrf_failed`, `forbidden`, `parser_busy`,
  `decompression_limit` and the rest), a 10 s wait for a parse slot, the child-JVM inspector, a
  tightened process rule in `security.md`, keeping orphan PDFs.
- Orchestrator error: the README sentence first approved for this card assumed a run step the
  README did not have.
- Follow-up review: security found the new timing bounds did not reliably catch regressions
  (a leaked environment passed 2 of 8 runs), so the checks were made outcome-based: a leaked JVM
  option changes the child's exit, and the killed-parent child reads a pipe that never ends.
- CI: one failure after local gates passed: a timing race in
  `PdfInspectorTest.outOfMemoryInTheParserIsAStorageErrorNotARefusal` on the Linux runner. The
  fix landed after the merge, so it ships in this follow-up. The repository was briefly made
  private, which broke dependency review and CodeQL until it was made public again.
- Interview note: "The bomb kept winning until the defense stopped trying to recognize it and
  simply ran the parser somewhere it could not hurt anything."

### T-014: Add local-network defenses: Host check, cookie CSRF, security headers, bind warning (2026-12-01)
- Pull request: https://github.com/vbhairishetty/cairn/pull/28
- Implementer: sde1-implementer (Sonnet); rounds: 3
- Most important finding (security, round 2 Medium R1): Spring Boot's form content filter read
  the whole body of PUT, PATCH and DELETE urlencoded requests before the Host check, with no cap.
  A rebinding page's 300 MB PUT with a foreign Host was read in full (heap +2.1 GB) before the
  421. Fixed by turning that filter off (Cairn takes only JSON and multipart) and making the
  Host check the first servlet filter; a 200 MB foreign-Host body is now refused after about
  3 MB read.
- Reviewer findings: 0 High, 2 Medium, 8 Low. Round 1: responses from the error dispatch
  (firewall rejections, `TRACE`) had no security headers and skipped the Host check, which the
  MockMvc header test could not see (found independently by security as S1); and the
  bind-warning test registered its own bean, so deleting the app's wiring left it green. Lows
  in rounds 2 and 3 were tests that a mutation did not fail (`@Import` hiding a missing
  `@Configuration`, Tomcat logging only its first parse error at INFO, a rejection handler no
  test could tell apart from the error page) and stale threat-model wording.
- Security findings: 0 High, 1 Medium, 5 Low. Lows: the error-dispatch headers (S1), the job
  404 echoing its path without a code, form-field CSRF tokens outside `/api` (for the
  dashboard card), an incomplete residual list, and no test pinning the Host check as the
  first filter (in TASKS.md).
- Rejected: nothing. The orchestrator fixed the last threat-model wording (N1) itself after
  both approvals, as a docs-only change, and said so in the hand-off.
- CI: passed first time.
- Director decisions: four earlier review notes added to the card (type-mismatch problem
  detail, Host-check coverage of the jobs path, the TM-19 'self'-only CSP, SameSite=Strict and
  header-only CSRF on `/api/**`); T-017 approved; Boot 4.2, Modulith 2.2 and Maven 3.10
  deferred until after v0.1.0, with the Dependabot pull requests closed.
- Interview note: "The Host check was first in the security chain, and that was the problem:
  a filter in front of the chain read the attacker's body before anyone asked who it was for."

### T-017: Fix the flaky JobWorkerPauseIT idle test (2026-12-02)
- Pull request: https://github.com/vbhairishetty/cairn/pull/29 (also carried the T-014 close-out)
- Implementer: sde1-implementer (Sonnet); rounds: 1
- Most important finding (review, Low): no test pins that `awaitIdle(Duration.ZERO)` returns
  false while a job runs; a mutation making a zero timeout return true left every jobs IT
  green. Older than this task; recorded in TASKS.md for the delete-everything card.
- Reviewer findings: 0 High, 0 Medium, 1 Low. The reviewer reproduced the flake on its own
  (old body 5 failures in 1,000 runs, fixed body 0 in 1,000) and mutation-checked that the
  fixed test still fails when the zero-timeout check is broken.
- Security findings: 0 High, 0 Medium, 1 Low: the commit message says the flake was "about 1
  in 100", but the measured rate was 2.6% (about 1 in 40); corrected in the PR description.
  Security confirmed the flake was the safe direction (busy while busy), not a defect that
  delete-everything could hit.
- Rejected: nothing.
- CI: passed first time. Two reviewer runs failed locally when parallel builds shared
  `target/` or Testcontainers; both passed when run alone.
- Director decisions: approved the card; the T-014 close-out rode in this pull request.
- Interview note: "The test was wrong, not the code: it asked a running worker whether it was
  idle, so the fix was to ask the question the way production does."

### T-020: Add the Aetna and Premera SBC fixtures, fetch them in CI, guard against committed PDFs (2026-12-02)
- Pull request: https://github.com/vbhairishetty/cairn/pull/30 (also carried the T-017
  close-out, the T-018 to T-022 cards and the director's extraction-child sentence in
  `security.md`)
- Implementer: sde1-implementer (Sonnet); rounds: 3
- Most important finding (review R1 Medium, security S1, found independently): the stub `curl`
  in the script tests ignored its arguments, so the defenses TM-17 marked as tested (no
  redirects, HTTPS only, curlrc ignored, 10 MB cap) could each be deleted with every test green.
  The stub now records its arguments; round 3 also caught bundled `-fsSL` and
  `--location-trusted`.
- Reviewer findings: 0 High, 3 Medium, 7 Low. Others: `git ls-files` without `-z` silently
  skipped non-ASCII names such as `résumé.bin` (R7); a root-only pathspec survived (R2); the
  stub never checked the URL (R3).
- Security findings: 0 High, 0 Medium, 10 Low. PDFBox opens PDFs with junk before the header or
  no header at all, so a header check alone is bypassable; a git binary-file guard now catches
  every compressed variant, and the all-ASCII hand-made case is recorded as residual risk.
- Rejected: nothing. The orchestrator added the final TM-17 residual sentence itself after both
  approvals (docs only).
- CI: passed first time; the fetch step printed OK for all three fixtures.
- Director decisions: the two fixtures (orchestrator's choice, approved); the CI workflow push;
  T-022 for the flaky `HostHeaderSecurityTest` byte bound, which failed 2 of 5 quiet local runs.
- Interview note: "A test that stubs a command but ignores how it is called proves nothing
  about the flags that make the command safe."

### T-018: Store raw cells and publish CellsExtracted from the extraction job (2026-12-03)
- Pull request: https://github.com/vbhairishetty/cairn/pull/31 (also carried the T-020
  close-out, the T-023 card, and the director's cut of the Rule Watcher and CLI `timeline`)
- Implementer: sde2-implementer (Opus); rounds: 3. The card itself went through three design
  readiness reviews (NOT_READY twice) before it was approved.
- Most important finding (security S1, Medium): the delete-everything defense (advisory locks
  plus a re-check that the document still exists) only worked under READ COMMITTED, and nothing
  pinned it. A probe with a REPEATABLE READ wipe left 5 rows of document text after "delete
  everything". Both the writer and `RawCells.deleteAll()` now pin READ COMMITTED, and the wipe
  refuses to run inside a caller's transaction. Round 2's tests covered only the writer's pin;
  both reviewers independently found the wipe's pin untested, and round 3 added that test.
- Reviewer findings: 0 High, 3 Medium, 5 Low. Others: the re-check's position after the lock
  was unpinned (moving it before the locks left every test green); the card promised a late
  commit "cannot happen", which the ADR correctly said it can (director accepted the narrowed
  window, R2a); the writers' and per-document advisory keys shared a namespace, which the
  reviewer probed into a real deadlock.
- Security findings: 0 High, 2 Medium, 4 Low (cell count cap, a lock-wait bound on the wipe,
  separate lock namespaces, Rule Watcher rule-file drift).
- Rejected: nothing. The implementer flagged its own card's namespace collision before review.
  The orchestrator corrected its own card twice after review (criterion 8 wording, N3).
- CI: passed first time.
- Director decisions: R2a (accept the narrowed late-commit window); the velocity check (2.3
  cards a day) and the cut of cut-list items 4 and 5; the rule-file edit; T-023.
- Interview note: "Locks and a re-check looked airtight until a reviewer changed one setting
  the code never pinned, and five rows of someone's health plan survived delete-everything."

### T-023: Add plan format version 2 for pharmacy limits and open-ended coverage periods (2026-12-03)
- Pull request: https://github.com/vbhairishetty/cairn/pull/32 (also carried the T-018 close-out
  and the acceptance of ADRs 0007 and 0008)
- Implementer: sde1-implementer (Sonnet); rounds: 2
- Most important finding (review R1, Medium): the design's list of contracts other modules build
  against, and `architecture.md`, still named v1 as the plan format, so a later card copying the
  contract would have targeted a version that cannot hold Premera's open-ended period or Aetna's
  prescription limit. Fixed in both (the rules edit with the director's approval), and the
  orchestrator's own T-021 card was found to point at v1 too (R4).
- Reviewer findings: 0 High, 1 Medium, 3 Low. The reviewer re-ran 40 local `jsonschema` cases,
  including `open_ended` missing or non-boolean.
- Security findings: 0 High, 0 Medium, 2 Low (both for the future validator card: no remote
  fetches, an automated golden test).
- Rejected: nothing. The orchestrator made the R1, R3 and R4 doc fixes itself, then the reviewer
  re-checked them.
- CI: passed first time.
- Director decisions: accept ADRs 0007 and 0008; keep the nullable `plan.coverage_end`; the
  `architecture.md` edit.
- Interview note: "Changing a schema version is easy; finding every document that still points
  at the old one is the real work."

### T-021: Write hand-checked golden files for the Aetna and Premera SBCs (2026-12-03)
- Pull request: https://github.com/vbhairishetty/cairn/pull/33 (also carried the T-023
  close-out, the widened T-024 scope and T-019 criterion 16)
- Implementer: the orchestrator (the card assigns golden data to it, as in T-006); rounds: 2
- Most important finding (review R1, Medium): the orchestrator's notes said only one coverage
  example per new SBC used an unparsed row. Mapping each scenario's CMS claim categories showed
  all three do, because the baby and fracture examples also use generic prescriptions. Raised
  with the director, who widened T-024 to multi-part cells.
- Writing the files surfaced three director decisions before review: the v1 plan format could not
  hold Premera's open-ended period or either plan's pharmacy limits (T-023, plan format v2);
  Premera exempts copayments from the deductible (bare copays get `deductible_applies: false`);
  and rehabilitation and childbirth cells split by setting or carrying a waiver clause.
- Reviewer findings: 0 High, 3 Medium, 4 Low. The reviewer re-read every value from page images
  (all matched) and hand-simulated Aetna's baby and fracture examples: Aetna's printed
  Copayments and Deductibles do not follow its own table (R3; the director kept Aetna and
  moved the decision to the Dec 7 checkpoint).
- Security findings: 0 High, 0 Medium, 1 Low: the log-privacy scan only knew Kaiser's text;
  added to T-019 as criterion 16.
- Rejected: nothing.
- CI: passed first time.
- Director decisions: decisions a, b, c (spelling variants, multi-part cell card, plan format v2);
  Premera 1a and 2a; widening T-024; R3a; T-019 criterion 16.
- Interview note: "Hand-checking three insurers' tables found that one insurer's own worked
  examples don't follow its own table."

### T-022: Make the foreign-host large-body test independent of socket buffers (2026-12-03)
- Pull request: https://github.com/vbhairishetty/cairn/pull/34 (also carried the T-021 close-out)
- Implementer: sde1-implementer (Sonnet); rounds: 1
- Most important finding (implementer): the card's criterion 4 could not hold. A foreign Host is
  refused before the form content filter runs, so only the loopback test can catch that filter
  being turned back on. The orchestrator corrected its card; both reviewers confirmed the wording.
- Reviewer findings: 0 High, 0 Medium, 3 Low (a stale TASKS note, an unclear error on an empty
  response, TM-11 provenance). The reviewer repeated both tests 1,000 times under a load average
  of 25 (2,087 runs, no failures, slowest answer 0.1 s against 5 s) and showed Tomcat's own 60 s
  timeout answers 400, so a blocked read can never pass.
- Security findings: 0 High, 0 Medium, 2 Low (draining after a refusal is untested; only
  urlencoded PUTs are probed). The new tests also catch a filter that reads 1 byte or 1 MB early,
  which the old byte bound likely missed.
- Rejected: nothing.
- CI: passed first time. Locally, the first full build hit a one-off 198 s timeout in the
  unrelated `UploadLimitsSecurityTest` under load; it passed alone and on rerun. Not retried away:
  the director approved T-025 to measure the parse limit under load.
- Director decisions: T-025.
- Interview note: "The old test measured how many bytes the operating system let through; the new
  one asks whether the server answered before reading, which no amount of load can fake."

### T-019: Extract text lines from PDFs in an isolated child process (2026-12-04)
- Pull request: https://github.com/vbhairishetty/cairn/pull/35 (also carried the T-022 close-out
  and the T-025 card)
- Implementer: sde2-implementer (Opus); rounds: 2. The card went through three design readiness
  reviews before approval; the final one caught that changing the child's working directory
  would have broken the relative jar path in production.
- Most important finding (review R1, Medium): the clamp of a line's box to the displayed width of
  a rotated (landscape) page was untested, because the only rotated test line fit inside both
  612 and 792 points; a mutant clamping at 612 survived. Wide lines on landscape SBCs would have
  had wrong boxes silently.
- Reviewer findings: 0 High, 1 Medium, 5 Low (stdout silencing pinned only by the Kaiser PDF, a
  page bound hard-coded to 50 survived, a confusing refusal message for Finder's `.DS_Store`).
  18 mutants, from the absolute classpath to the child's deadline, are each caught by a test.
- Security findings: 0 High, 0 Medium, 6 Low. The child wrote PDFBox's font cache to the user's
  home folder (now confined to the work folder); the image-decoding proof covered one placement
  (now nine, with four more probed); a privacy test checked nothing on two early-failure paths;
  the cleaner matched any `extract-*.part`; a malformed font cache is never rebuilt (follow-up).
- Rejected: nothing. The orchestrator corrected its own card twice (criterion 7's page bound).
- CI: passed first time (build 3 min 20 s; the full local build now takes 10 to 20 minutes).
- Director decisions: push once security passes; T-025 to measure the upload time limit, which
  timed out in three local full builds under load during this task.
- Interview note: "Security hid oversized images in nine places a PDF can hold them, and probed
  four more, and showed with a 64 MB process that none was decoded."

### T-025: Bound every request in the upload-limits test and measure the time limit under load (2026-12-05)
- Pull request: https://github.com/vbhairishetty/cairn/pull/36
- Implementer: sde1-implementer (Sonnet); rounds: 3
- Most important finding (security S1 Medium and review R1 High, found independently): the round 2
  "child under load" measurement timed the app's own 30-second timer, not the separate PDF
  process. Raising the decode budget to reach the child made the in-app budget decode the whole
  bomb inside the timer; the child started only after the answer. The orchestrator had already
  reported the limit as "held" to the director and corrected that. Round 3 drove the child
  directly with start-time evidence: it starts within 44 ms and runs out of memory within 4.6 s.
- Reviewer findings: 2 High, 1 Medium, 4 Low. The second High was that criterion 2a could not be
  met as worded (a bomb exhausts the child's heap long before 30 s); the director reworded it to
  what was measured (2a-a). Others: a stalled-server test that would hang without its own timeout,
  an IPv4-only test URI, unnamed awaited futures.
- Security findings: 0 High, 1 Medium, 5 Low (wording of the measured figures, a log-entry
  overclaim in T-019's interview note).
- Rejected: the round 2 measurement and the orchestrator's "limit held" summary.
- CI: passed first time.
- Director decisions: T-025 itself; criterion 2a added, then reworded (2a-a).
- Interview note: "Two layers answered with the same error code, so the only way to know which
  limit held was to record when the child actually started."

### T-026: Parse cost-sharing cell text into typed rules (2026-12-05)
- Pull request: https://github.com/vbhairishetty/cairn/pull/37; built in a parallel git worktree
  next to T-025 (director, 2026-12-04)
- Implementer: sde2-implementer (Opus); rounds: 2. The card was READY_WITH_FIXES after its
  readiness review (signatures, the exemption scope, a reason for each of the 20 unparsed golden
  texts, no flaky timing).
- Most important finding (review R1, Medium): nothing pinned that "minimum and maximum" outranks
  "extra condition"; the repeated-role guard shielded the only test case, so swapping the two
  checks left every test green.
- Reviewer findings: 0 High, 1 Medium, 3 Low (24 of 27 mutants killed in round 1; two survivors
  were equivalent layered guards).
- Security findings: 0 High, 0 Medium, 2 Low. 300,000 random and targeted inputs: no exception,
  slowest call 0.5 ms; no path lets a hostile number reach `BigDecimal` or make `Money` throw.
- Rejected: nothing.
- CI: passed first time.
- Director decisions: approve the card; push once security passes.
- Interview note: "All 180 cells of three insurers' tables parse exactly, and every cell the
  grammar cannot read says why, instead of guessing."

### T-027: Tag each extracted line with its SBC section and refuse non-SBCs (2026-12-05)
- Pull request: https://github.com/vbhairishetty/cairn/pull/38 (the first squash-merged pull
  request; also carried the one-commit-per-PR rule and the README extraction row)
- Implementer: sde2-implementer (Opus); rounds: 1. The card went through two readiness reviews:
  the first found the orchestrator had claimed all three SBCs split "Common Medical Event" the
  same way after checking only Aetna; the rules were then confirmed against a real child run of
  all three fixtures before the card was approved.
- Most important finding (implementer): once the child refuses non-SBCs, existing tests that
  upload a one-line synthetic PDF would be refused; their fixtures now carry two required
  headings, with no assertion weakened.
- Reviewer findings: 0 High, 0 Medium, 3 Low (13 of 15 mutants killed; the survivors are
  unrealistic layouts).
- Security findings: 0 High, 0 Medium, 2 Low. Raised a product gap the director decided: dental,
  vision and brochure uploads would always fail as `not_an_sbc` (decision (a)).
- Rejected: nothing.
- CI: passed first time after resolving a threat-model conflict with T-025.
- Director decisions: the design wording for the heading rule; push; README row "In progress";
  decision (a); one commit per PR and squash-only merges.
- Interview note: "Position-sorted extraction interleaves table headers differently in every
  insurer's PDF, so the section finder keys on the one column header all three always print."

### T-032: Create an extraction job only for SBC uploads (2026-12-05)
- Pull request: https://github.com/vbhairishetty/cairn/pull/39 (also closed T-025 to T-027)
- Implementer: sde1-implementer (Opus); rounds: 1. Ran in its own worktree beside the T-029 and
  T-028 card drafting.
- Most important finding (orchestrator): the implementer's 21 skipped integration tests were the
  fixture tests, skipped because the worktree had not fetched the SBC PDFs; the orchestrator's
  gate run fetched them first and ran all 148.
- Reviewer findings: 0 High, 0 Medium, 3 Low (four mutants, including dropping the JSON null,
  all caught). Two Lows were older design text (section 4 pipeline and the section 7 row) still
  saying every upload gets a job; fixed with director-approved wording.
- Security findings: 0 High, 0 Medium, 3 Low (logged in TASKS.md: limit tests for other kinds,
  re-extract must refuse non-SBCs, old failed jobs stay until delete-everything).
- Rejected: nothing.
- CI: passed first time on the pull request. The post-merge run on `main` failed once before
  compiling (Maven Central returned 429 Too Many Requests for a plugin); a re-run of the failed
  job passed. Not counted as a CI failure after local gates.
- Director decisions: approve the card; push with the two wording fixes.
- Interview note: "A one-line change still left the design contradicting itself in two other
  places; grep the whole design for the old behavior, not just the row the card names."

### T-029: Shared plan types and the validated plan (2026-12-05 to 2026-12-16)
- Pull request: https://github.com/vbhairishetty/cairn/pull/43 (also closed T-032)
- Implementer: sde2-implementer (Opus); rounds: 3. The card took two readiness reviews: the first
  moved the scenario, limit-kind and plan-kind enums into `common` and raised the plan-level
  deductible facts, which the director decided as D2a (copay exemption and pharmacy limits in
  v0.1.0); the second found the D2a pseudocode never used the pharmacy counters and fixed the
  worst-case, property and reconciliation text to match.
- Most important finding (reviewer): `plansDifferWhenAnyPartDiffers` covered 4 of 10 fields, so
  dropping any of the other six from `equals` left the suite green; now one case per argument.
- Reviewer findings: 0 High, 1 Medium, 4 Low. Section 6 matched the approved wording byte for
  byte.
- Security findings: 0 High, 0 Medium, 5 Low. `DeductibleTreatment` printed its source record,
  which the project's own log scan rejected; rates trusted a `BigDecimal` subclass; nulls were
  checked before the copy; an attached exception cause. All fixed with tests.
- Rejected: nothing. The "in review" status commit was pushed after the merge snapshot and did
  not reach `main`; the close-out sets DONE.
- CI: passed first time.
- Director decisions: D2a; approve the card and its section 6 wording; push.
- Interview note: "A hand-written equals over ten fields needs ten tests, one per field; a test
  named 'any part differs' that checks four is a false comfort."

### T-028a: Collect table shapes in the extraction child (2026-12-05 to 2026-12-16)
- Pull request: https://github.com/vbhairishetty/cairn/pull/44
- Implementer: sde2-implementer (Opus); rounds: 3. The table card was split in two after a
  readiness review found the output parser would reject every multi-cell row; the orchestrator's
  prototype showed row grouping by vertical gap fitted the fixtures only at exactly 6 pt, so the
  design moved to the drawn cell rectangles (180 of 180 cells, stable under perturbation).
- Most important finding (reviewer): cap tests were built from the cap constants, so a cap raised
  a hundredfold passed every test; now literal inputs. Security then found a string `/Subtype`
  form reached PDFBox and form re-parsing was unbounded; fixed with a `/Form` name check and a
  1,000 form-draw cap.
- Reviewer findings: 0 High, 1 Medium, 7 Low (killed 24 of 26 mutants in round 1, all in round 2).
- Security findings: 0 High, 0 Medium, 4 Low. Accepted with the orchestrator's reason: a large
  form drawn many times still reaches the child's time limit, as the text stripper already does;
  a follow-up card bounds the stripper.
- Rejected: nothing.
- CI: passed first time.
- Director decisions: approve the card; push.
- Interview note: "The safest way to run a PDF engine on untrusted input is an operator
  allowlist: it removes whole classes of decoding instead of trusting each one is lazy."

### T-033: Make CI survive Maven Central rate limiting (2026-12-16)
- Pull request: https://github.com/vbhairishetty/cairn/pull/45 (also moved v0.1.0 to Dec 30 and
  the plan diff to v0.1.1)
- Implementer: junior-implementer (Opus); rounds: 3. The card asked for Maven retry settings in
  `.mvn/maven.config`; the implementer found BuildGuard (TM-14) forbids that file and, with
  javap, that Maven 3.9.16 already retries 429 three times. Orchestrator decision: ship only the
  cache split.
- Most important finding (reviewer): the card's root cause was wrong (the orchestrator's error).
  Run logs showed the compile-only CodeQL job, not jqwik-ban, saved the shared setup-java cache,
  so jqwik-ban was still exposed; both test jobs now have their own keys.
- Reviewer findings: 0 High, 1 Medium, 4 Low.
- Security findings: 0 High, 1 Medium, 1 Low. S1: `restore-keys` (added in round 2) would carry a
  poisoned main entry forward forever; removed, so a pom change starts clean.
- Rejected: nothing.
- CI: green; the first run saved `maven-build-Linux-...` and `maven-jqwik-ban-Linux-...`, and a
  re-run (run 49887690908, attempt 2) logged `Cache restored from key` for both (criterion 3).
- Director decisions: approve the card; push once security passes; the Dec 16 date and cut.
- Interview note: "Read the CI logs for which job actually wrote a cache before trusting a root
  cause; GitHub cache keys are immutable, so the first writer wins."

### T-030: Compute a plan's yearly cost with the six-step engine (2026-12-16)
- Pull request: https://github.com/vbhairishetty/cairn/pull/46
- Implementer: sde2-implementer (Opus); rounds: 2. The card took one readiness review that checked
  every hand-worked number and raised two money rules the director decided: R1a (more emergency
  physician than facility visits is rejected) and R3a (the deductible is reduced only by the part
  actually paid after a cap).
- Most important finding (reviewer): the arithmetic matched 12 independent hand-worked cases to
  the cent, but the decided check order and the exact-network rule for pharmacy limits had no
  test; moving the R1a throw or adding an rx fallback passed every test. Both are now pinned.
- Reviewer findings: 0 High, 2 Medium, 6 Low.
- Security findings: 0 High, 0 Medium, 4 Low (the High scenario can exceed the 1,000 count cap,
  a decision for T-031; R1a reachable from user input; Money keeps a BigDecimal subclass; the
  threat model did not name the engine bounds). Follow-ups are in TASKS.md.
- Rejected: nothing. The orchestrator restored the design clause "Copays and coinsurance do not
  reduce it", which the implementer had dropped while applying the R3a sentence.
- CI: passed first time. Before the push, the orchestrator found its own squash would have
  reverted PR #45 (a failed merge of `main` it had not noticed) and rebuilt the commit.
- Director decisions: D2a, D8a, R1a, R3a; approve the card; push once security passes.
- Interview note: "A squash onto a newer main silently reverts whatever the branch never merged;
  check the diff's file list before every push."

### T-028b: Read the SBC services table into rows and columns (2026-12-16)
- Pull request: https://github.com/vbhairishetty/cairn/pull/47 (also closed T-030 and T-033)
- Implementer: sde2-implementer (Opus); rounds: 3. The card took four readiness reviews. The
  orchestrator's prototype showed that grouping lines by vertical gap fitted the fixtures only at
  exactly 6 pt, so rows and columns come from the drawn cell rectangles (180 of 180 network
  cells). The implementer stopped twice with real data: a "What You Will Pay" heading spans both
  network columns on 8 of 10 pages (title-row join, Q1), and a strict straddle rule failed those
  same 8 pages (orchestrator: title-row exception limited to the network columns).
- Most important finding (reviewer, High): a shortcut for continued rows ran before the multi-row
  check, so a crafted network cell spanning two rows put a price under the wrong service with no
  fallback. Security then found a run straddling a column border merged two networks' values into
  one cell (Medium); both now fall back.
- Reviewer findings: 1 High, 2 Medium, 3 Low.
- Security findings: 0 High, 1 Medium, 4 Low.
- Rejected: nothing. The orchestrator hand-checked the expectation files against an independent
  reading (90 rows, all fields equal).
- CI: passed first time; a merge conflict in TM-08 with T-030 was resolved by keeping both
  sentences.
- Director decisions: approve the card; push once security passes.
- Interview note: "A geometric reader needs one rule per failure shape, and each shortcut must run
  after the general guard, not before it."

### T-031a: Raise the engine's usage count cap to 2,001 (2026-12-16)
- Pull request: https://github.com/vbhairishetty/cairn/pull/48 (also closed T-028b)
- Implementer: sde1-implementer (Opus); rounds: 1. The card came out of the T-031 readiness review,
  which split the scenario work into three cards after finding the High scenario exceeded the
  1,000 cap (director decision c).
- Most important finding: none blocking; the reviewer killed mutants of the cap (1,000, 2,000,
  2,002) and the message, and the security reviewer probed the largest reachable total,
  6,723,099,379.17, inside Money.
- Reviewer findings: 0 High, 0 Medium, 2 Low.
- Security findings: 0 High, 0 Medium, 3 Low (the 1,000 user-entry cap is now also stated as
  planned in TM-16; a loose time bound; response size for the comparisons API, logged).
- Rejected: nothing.
- CI: passed first time.
- Director decisions: decision c; approve the card; push once security passes.
- Interview note: "When a scenario derives inputs from user input, size the engine cap for the
  derived value, and keep the user-entry cap separately at the edge."

### T-034a: Expose extracted cells to normalize and create the normalize plan tables (2026-12-16)
- Pull request: https://github.com/vbhairishetty/cairn/pull/49
- Implementer: sde1-implementer (Opus); rounds: 3. The first normalize card was split in two after a
  readiness review; the orchestrator captured the real child output for all three fixtures to settle
  network titles, labels, the copay exemption and continued notes before writing T-034b.
- Most important finding (security, Medium): `NormalizedPlans.deleteAll` had no transaction guard, so
  delete-everything run in the wrong order could miss plan rows a writer was committing; the reviewer
  reproduced the gap, and the wipe now refuses an outer transaction and runs after the cell wipe.
- Reviewer findings: 0 High, 2 Medium, 5 Low (one Medium was the orchestrator's own design wording,
  which promised a review rule the director had not approved; it was narrowed back).
- Security findings: 0 High, 1 Medium, 4 Low.
- Rejected: nothing.
- CI: passed first time.
- Director decisions: 1a and 2a; approve the card and the data-and-privacy wording; push once
  security passes.
- Interview note: "Every per-module wipe of data a locked writer produces must run after the locked
  wipe and outside any transaction, or it races the writer."
