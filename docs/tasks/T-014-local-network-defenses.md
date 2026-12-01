---
id: T-014
title: Add the local-network defenses: bind address, Host check, CSRF and security headers
status: IN_PROGRESS
complexity: medium
risk: medium
agent: sde1-implementer
modules: [web]
branch: security/T-014-local-network-defenses
depends_on: [T-012]
design_refs: ["docs/designs/cairn.md#8-privacy-reliability-testing-cicd-observability-and-git", ".claude/rules/security.md"]
threats: [TM-06, TM-07, TM-11]
---

# T-014: Add the local-network defenses: bind address, Host check, CSRF and security headers

## Goal

Make sure only this machine's browser, on this machine, can use Cairn: no listening on the
network by default, no access from other websites through DNS rebinding, and no forged
state-changing requests.

## Context

Design section 8 and `.claude/rules/security.md`:
- The server binds to `127.0.0.1` by default. Binding elsewhere (inside the container,
  `0.0.0.0`) is an explicit setting that logs a startup warning.
- Requests whose `Host` header is not `localhost`, `127.0.0.1` or `[::1]` (any port) are
  rejected (TM-11, DNS rebinding).
- CSRF protection on every state-changing request, including the JSON API: the token travels in
  a cookie and must be echoed in the `X-XSRF-TOKEN` header; `GET /api/v1/csrf` returns it for
  curl users.
- Headers: `Content-Security-Policy` with no inline scripts, `X-Content-Type-Options: nosniff`,
  `Referrer-Policy`, `X-Frame-Options: DENY`.
- T-012 adds Spring Security with no login; this card configures it.

## Acceptance criteria

1. Given default configuration, When the app starts, Then `server.address` is `127.0.0.1`.
   Given a configured address other than loopback, Then the app starts and logs one warning
   naming the setting (not the network). `BindAddressTest` covers both.
2. Given a request with `Host: evil.example` (and variants: an IP that is not loopback,
   `localhost.evil.example`, a missing Host, an absolute-URI request line with a foreign host),
   Then the response is `421` or `400` with a problem detail, before any controller runs.
   `localhost`, `127.0.0.1` and `[::1]` with or without a port are allowed.
3. Given a `POST /api/v1/documents` without a valid CSRF token, Then `403`. With the cookie
   token echoed in `X-XSRF-TOKEN`, Then it proceeds. `GET /api/v1/csrf` returns the token.
4. Given any response, Then the four security headers are present with the values above.
5. Given `docs/threat-model.md`, Then TM-06, TM-07 and TM-11 are marked tested with their test
   names, and TM-07's status reflects that `ComposePortsTest` already exists (T-003).
6. Given `GET /api/v1/jobs/not-a-uuid` (a `MethodArgumentTypeMismatchException`), Then the
   response is a `400` problem detail with code `invalid_request` and fixed detail text, and the
   client's value appears in neither the body's `detail` nor the logs. The
   `DefaultHandlerExceptionResolver` log level is then lowered back from `ERROR` (it was raised
   in T-015 only for this case). `ErrorResponseTest` covers it. (T-013 security S3.)
7. Given the Host check, Then `HostHeaderSecurityTest` also covers `/api/v1/jobs/{id}` and
   `/api/v1/documents`. (T-013 security S3.)
8. Given any response, Then the `Content-Security-Policy` names no host other than `'self'` for
   default-src, script-src, style-src, font-src, img-src and connect-src (TM-19, the header part
   of `ExternalAssetsSecurityTest`; the template check comes with the dashboard card).
9. Given the CSRF cookie, Then it is `SameSite=Strict`, `Path=/` and not `HttpOnly` (the
   dashboard script must read it), and state-changing `/api/**` requests accept the token only
   from the `X-XSRF-TOKEN` header, never from a form field or query parameter. (T-012 security S3.)

Criteria 6 to 9 were added on 2026-12-01 by the director from earlier review notes.

## Out of scope

- The dashboard pages and Swagger UI (later cards; they must send the token).
- TLS (local only; no TLS in v1).

## Files

| Action | Path | Purpose |
| --- | --- | --- |
| create | `src/main/java/app/cairn/web/internal/...` | security filter chain, Host check filter, bind-address startup check, CSRF endpoint |
| modify | `src/main/resources/application.yml` | `server.address: 127.0.0.1` default |
| modify | `docs/threat-model.md` | TM-06, TM-07, TM-11 status |
| create | tests under `src/test/java/app/cairn/web/` | see below |

## Public API

`GET /api/v1/csrf` returning the token. No Java public API change.

## Data

- None.

## Tests required

| Test | Level | Covers |
| --- | --- | --- |
| `BindAddressTest` | security (TM-07) | 1 |
| `HostHeaderSecurityTest` (table of allowed and rejected hosts) | security (TM-11) | 2 |
| `CsrfSecurityTest` | security (TM-06) | 3 |
| `SecurityHeadersApiTest` | API | 4 |

## Security and privacy

- Trust boundaries touched: HTTP requests, the local network.
- Threats: TM-06, TM-07, TM-11.

## Gates

All gates in `/verify-gates` pass.

## Definition of done

- [ ] Every acceptance criterion has a passing test
- [ ] Gates pass, verified by the orchestrator
- [ ] Independent review: APPROVE
- [ ] Security review: PASS
- [ ] CI green on the pull request
- [ ] Director merged the pull request

## Open questions

- none
