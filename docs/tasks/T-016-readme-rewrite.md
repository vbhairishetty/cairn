---
id: T-016
title: Replace the README and remove the Ollama exception from v0.1.0
status: IN_PROGRESS
complexity: low
risk: medium
agent: orchestrator
modules: [docs]
branch: docs/T-016-readme
depends_on: []
design_refs: ["docs/designs/cairn.md#8-privacy-reliability-testing-cicd-observability-and-git", "docs/designs/cairn.md#12-7-day-roadmap"]
threats: [TM-08]
---

# T-016: Replace the README and remove the Ollama exception from v0.1.0

## Goal

Publish the director's new README, true to the design and the merged code, and make every
privacy statement agree that v0.1.0 makes no outbound calls now that Ask Cairn is cut.

## Context

The director supplied a new README (2026-11-30). Ask Cairn was cut from v0.1.0 on Nov 30, so
the Ollama exception in the privacy rules no longer applies to v0.1.0. Director decisions
(2026-11-30):
- Make the five accuracy fixes the orchestrator found (Docker needed to build; delete-all is
  planned and covers all user data; the diagram's "What changed" and checklist come after
  the checks; "every code change" is reviewed; the F-1 subsidy claim gets a source).
- Only the Progress table describes today; every planned feature uses "will".
- The tech stack is split into "In use today" (only what is in `pom.xml` or
  `docker-compose.yml` on `main`) and "Planned".
- Ollama: v0.1.0 makes no outbound calls. Update `.claude/rules/security.md` line 48,
  `CLAUDE.md`'s tech stack and the design (lines 73, 205, 210, 463, 703), with Ollama listed
  as planned for Ask Cairn after v0.1.0. `.claude/rules/ai-features.md` stays as is.
- Add a rule to `.claude/rules/git-and-delivery.md`: every feature pull request updates its
  row in the README Progress table.
- Show the director the list of changed files before opening the pull request.

## Acceptance criteria

1. Given `README.md`, When it is read, Then it is the director's text with only the approved
   fixes, the tense rule and the stack split, and every claim matches the design or the
   merged code.
2. Given every link in `README.md`, When it is followed, Then it resolves; the Mermaid
   diagram renders.
3. Given `security.md`, `CLAUDE.md` and the design, When they are read, Then none says v0.1.0
   calls Ollama; Ollama appears only as planned for Ask Cairn after v0.1.0.
4. Given `git-and-delivery.md`, Then it has the Progress-table rule.

## Out of scope

- Run instructions in the README (the card that makes the app run end to end).
- `.claude/rules/ai-features.md` and the `ask` module package.

## Files

| Action | Path |
| --- | --- |
| replace | `README.md` |
| modify | `docs/designs/cairn.md` (lines 73, 205, 210, 463, 703) |
| modify | `CLAUDE.md`, `.claude/rules/security.md`, `.claude/rules/git-and-delivery.md` |
| modify | `TASKS.md`, this card |

## Tests required

| Test | Level | Covers |
| --- | --- | --- |
| Claim-by-claim check against the design and code | review (orchestrator, independent reviewer) | 1 |
| Link check and a local Mermaid render | review | 2 |
| Security review of the privacy statements | review | 3 |

## Security and privacy

- A privacy claim changes (no outbound calls in v0.1.0), so the security review runs.

## Gates

All gates in `/verify-gates` pass (no code changes).

## Definition of done

- [ ] Every acceptance criterion met
- [ ] Independent review: APPROVE
- [ ] Security review: PASS
- [ ] Director saw the changed-file list
- [ ] CI green on the pull request
- [ ] Director merged the pull request

## Open questions

- none
