# Cairn

Trail markers for your health coverage.

Cairn is a free, open-source, self-hosted tool that will help you choose an employer health
plan, use the benefits you already pay for, and avoid gaps in coverage. It will have extra
guidance for F-1 students moving to OPT and STEM OPT. It will run on your own machine, for one
person, with no account and no login.

> **Status:** in active development. v0.1.0 is planned for **Dec 30, 2026**. The features
> below are planned, not working yet. See [Progress](#progress) for what exists today.

## Why Cairn

Choosing a health plan usually means reading a stack of PDFs in under an hour, and many
people get it wrong.

- Employer coverage is the largest group in the US, covering almost 157 million people under
  65 ([KFF](https://www.kff.org/health-costs/issue-brief/2026-employer-health-benefits-survey/)).
- In one study, more than 80% of employees at a Fortune 100 company picked the wrong plan
  ([Dallas News](https://dallasnews.com/business/health-care/2019/10/30/3-tips-for-choosing-the-right-health-plan-to-match-your-needs)).
- Good decision tools exist, but they are sold to employers. If your employer did not buy
  one, you get the PDFs.

Graduating F-1 students face one more problem: the school plan often ends weeks before the
employer plan starts, and from January 1, 2027, F-1 holders on OPT and STEM OPT cannot get
marketplace premium subsidies ([Pub. L. 119-21, section 71301](https://www.congress.gov/119/plaws/publ21/PLAW-119publ21.pdf),
[F1Jobs](https://www.f1jobs.io/resources/blog/aca-marketplace-subsidies-end-2027-h1b-f1-opt)).
Cairn will show where those gaps fall and which rules apply, with sources.

## What Cairn will do

- **Compare plans.** Upload the Summary of Benefits and Coverage (SBC) PDFs for your plans.
  Cairn will show the expected, best and worst yearly cost of each plan for the care you
  expect to use.
- **Free-benefits checklist.** A personal list of preventive care your plan covers at no cost,
  with reminders you will import into your calendar as an `.ics` file.
- **What changed since last year?** A rule-by-rule comparison of two versions of the same
  plan.
- **OPT and STEM OPT coverage timeline.** The days without coverage between a school plan and
  an employer plan, and the rules that apply on those dates, each with its source.

## What makes it different

- **Every number will show where it came from.** A cost will link to a line in the PDF, a
  value you entered, a labeled price assumption, or the breakdown it was calculated from.
- **It will never guess.** When a value in a PDF is unclear, Cairn will ask you to confirm
  it instead of making one up. A plan with unconfirmed values will never be ranked as the
  best choice.
- **The math will be checked against official examples.** Every SBC includes worked coverage
  examples, such as having a baby. Cairn will recalculate them and flag a plan when its
  result does not match.
- **Rules will be data with dates and sources.** Each rule will record when it takes effect,
  where it comes from and when it was last verified. A rule not checked in 90 days will be
  marked stale.
- **No AI will do the math.** Costs will come from plain, tested Java code, so the same input
  always gives the same answer.

## How it works

```mermaid
flowchart LR
    A[Upload SBC PDF] --> B[Store and fingerprint]
    B --> C[Background job]
    C --> D[Extract table cells]
    D --> E[Turn text into plan rules]
    E --> F{Checks pass?}
    F -- no --> G[Ask you to confirm]
    G --> E
    F -- yes --> H[Cost engine]
    H --> I[Compare plans]
    F -- yes --> J[What changed]
    F -- yes --> K[Free-benefits checklist]
    R[(Versioned rules)] --> H
    R --> L[OPT timeline]
```

1. **Upload.** The PDF will be checked (size, page count, real PDF), stored under a generated
   name and fingerprinted, so the same file will never be processed twice.
2. **Extract.** A background job will read the PDF and pull out each table cell, keeping its
   page and position.
3. **Normalize and validate.** Phrases like "$30 copay after deductible" will become typed
   rules. Sanity checks will run, such as "the out-of-pocket maximum is at least the
   deductible". Anything doubtful will wait for you to review.
4. **Estimate.** The cost engine will calculate yearly costs for your usage and reconcile the
   plan's own coverage examples.
5. **Show.** The dashboard and the command line will show the comparison, the checklist, the
   changes and the timeline.

The app is a modular monolith: one Spring Boot application split into modules (`documents`,
`jobs`, `extract`, `normalize`, `validate`, `engine`, `diff`, `rules`, `timeline`,
`reminders`, `profile`, `web` and `cli`) whose boundaries are checked by a test on every
build. The full design is in [docs/designs/cairn.md](docs/designs/cairn.md).

## Privacy

- **Everything will stay on your machine.** Apart from its own local database, v0.1.0 will make
  no network connections. Downloads (Docker images, and Maven and its dependencies when you
  build from source) will happen only during setup and build, and will carry none of your
  data.
- **Minimal data.** Cairn will use an age band instead of a birth date, and will not ask for
  names, member IDs, email addresses or medical history. It will store a coverage tier and,
  only if you choose the OPT path, a visa category. Your uploaded PDFs and the text extracted
  from them will be stored locally until you delete them.
- **Delete everything.** A button in the app and the `cairn delete-all` command will remove
  all your data: uploaded PDF files, extraction jobs, extracted data, plans, review items,
  coverage-example checks, estimates, reminders, timeline events and your profile, and reset
  price assumptions to their defaults. Deleting will not securely erase disk blocks or remove
  copies in your backups.
- **Calendar files.** If you import a reminder file into a synced calendar such as iCloud or
  Google Calendar, that provider will store its events.
- **No encryption of its own.** Cairn will rely on your computer's disk encryption, such as
  FileVault on a Mac.

## Progress

| Area | Status |
| --- | --- |
| Build, quality gates and CI | Done |
| Module structure with enforced boundaries | Done |
| Database and migrations (Postgres, Flyway) | Done |
| Money and source tracking types | Done |
| Reference SBC fixture and plan schema | Done |
| CMS coverage-example claim data | Done |
| Background job queue and worker | Done |
| PDF upload with limits and dedupe | Done |
| Extraction, normalization and validation | In progress |
| Cost engine and plan comparison | In progress |
| Free-benefits checklist and reminders | Planned |
| OPT and STEM OPT timeline | Planned |
| Dashboard, command line and Docker image | Planned |

**After v0.1.0:** "Ask Cairn" (questions about your plan, answered only from your documents,
with sources), a red-flag scanner for international student plans, dental and vision
parsing, a provider finder, and "What changed since last year" (in v0.1.1).

## Build from source

You need JDK 21 and a running Docker (the integration tests start Postgres in a container).
The Maven wrapper downloads Maven for you.

```
./mvnw clean verify
```

This runs the formatting check, the compiler checks, the tests and the coverage gate.
Instructions to run the app with Docker Compose will be added when the first feature works
end to end.

## How Cairn is built

Cairn is built with an AI-directed, human-verified workflow. AI agents write the code and
tests against an approved design. A separate reviewer and a security reviewer check every
code change, and a person reviews and merges every pull request. Read more:

- [The design](docs/designs/cairn.md)
- [Architecture decision records](docs/adr/)
- [The threat model](docs/threat-model.md)
- [The AI workflow log](docs/ai-workflow.md)

## Tech stack

**In use today:** Java 21, Spring Boot 4.1 (web, JDBC, security, validation), Spring Modulith,
PostgreSQL 16 with pgvector, Flyway, Apache PDFBox 3, Maven, JUnit 6, Testcontainers,
Spotless, Error Prone, JaCoCo, Docker Compose and GitHub Actions.

**Planned:** Tabula-java, Thymeleaf with Chart.js,
picocli, iCal4j and springdoc-openapi, and after v0.1.0 a local Ollama model for Ask Cairn.

## Not advice

Cairn provides estimates and general information. It is not insurance, financial, legal or immigration advice. Confirm coverage with your insurer and immigration questions with your school's international student office.

## License

Cairn is licensed under the Apache License 2.0. See [LICENSE](LICENSE).
