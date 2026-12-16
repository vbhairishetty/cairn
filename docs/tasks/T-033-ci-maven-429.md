---
id: T-033
title: Make CI survive Maven Central rate limiting
status: IN_PROGRESS
complexity: low
risk: medium
agent: junior-implementer
modules: []
branch: ci/T-033-maven-429-retry
depends_on: []
design_refs: [".claude/rules/git-and-delivery.md#ci-github-actions"]
threats: []
---

# T-033: Make CI survive Maven Central rate limiting

## Goal

A "429 Too Many Requests" from Maven Central no longer fails a CI run. Twice (after PRs #39 and
#44 merged) the `build` job on `main` failed before compiling because
`maven-surefire-plugin:3.6.1` could not be downloaded; a re-run passed both times.
The same exposure applies to `jqwik-ban`, which also runs `./mvnw test` and downloads the plugins.

## Context

- `.github/workflows/ci.yml`: `build` and `jqwik-ban` used `setup-java` with `cache: maven`, which
  keys `~/.m2/repository` on `pom.xml` only. The `codeql` job in `codeql.yml` shares that key and
  runs `./mvnw -B clean compile`, which never downloads surefire or failsafe. Run 46758660672 logged
  `Cache saved with the key: setup-java-Linux-x64-maven-72397c8d...` from CodeQL, so the shared
  entry lacks the plugins. `build` (`./mvnw -B clean verify`) and `jqwik-ban` (`./mvnw -B test`)
  both download them on every run, so both are exposed to the 429. T-033 gives each of them its
  own `actions/cache` key (`maven-build-...`, `maven-jqwik-ban-...`) with `restore-keys` so a pom
  change starts warm. `codeql` keeps setup-java's cache.
- Verified (junior-implementer, 2026-12-16): `.mvn/wrapper/maven-wrapper.properties` pins Maven
  3.9.16, which bundles `maven-resolver-transport-http-1.9.27.jar`. javap on its
  `HttpTransporter.class` shows `aether.connector.http.retryHandler.serviceUnavailable` with
  default `429,503` and `retryHandler.count` with default 3. So 429 is already retried 3 times,
  with a wait of attempt times 5 seconds (or Retry-After).
- `.mvn/maven.config` must be absent or blank: `BuildGuard` and `JqwikBanSecurityTest` (TM-14)
  enforce it, and `.mvn/jvm.config` must equal its committed lines.
- Workflow files change only through a card, and the director approves before the push
  (`git-and-delivery.md`).

## Acceptance criteria

1. Given Maven 3.9.16 (Resolver 1.9.27), Then HTTP 429 and 503 are already retried 3 times by
   default (verified with javap on `HttpTransporter`). No `.mvn/maven.config` is added, because
   BuildGuard (TM-14) forbids it.
2. Given `ci.yml`, Then `build` and `jqwik-ban` each save and restore `~/.m2/repository` under
   their own key (`maven-build-...` and `maven-jqwik-ban-...`: the job name plus the `pom.xml`
   hash) with no `restore-keys`, so a pom change starts from an empty repository (TM-15); CodeQL alone keeps the
   setup-java cache; action versions stay pinned by commit SHA.
3. Given a local run, Then `./mvnw clean verify` still passes, and the CI run on the pull request
   passes; the report shows from the job logs of a second run `Cache restored from key: maven-build-Linux-...`
   and `Cache restored from key: maven-jqwik-ban-Linux-...`.
4. No other workflow behavior changes (same gates, same triggers, same timeouts).

## Files

| Action | Path | Purpose |
| --- | --- | --- |
| modify | `.github/workflows/ci.yml` (and `codeql.yml` only if it shares the key) | separate cache keys |

## Tests required

| Test | Level | Covers criteria |
| --- | --- | --- |
| CI run on the pull request (and a re-run showing a cache hit) | CI | 2, 3 |
| Local `./mvnw clean verify` | gates | 1, 3 |

## Security and privacy

- No secrets, no new permissions, no new actions; pinned SHAs unchanged.

## Gates

All gates in `/verify-gates` must pass.

## Open questions

- none
