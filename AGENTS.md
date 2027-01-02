# AGENTS.md

Guidelines and local verification commands for contributors and coding agents working in `Backend_EUFrame_Next`.

## Prerequisites

- Java 21 (Temurin) and Apache Maven
- Node.js 22+ (for SBOM/OSV dependency audit scripts in `tools/`; CI uses Node.js 24 for cross-repo API caller auditing with `Frontend_EUFrame_Next`)
- Running Docker daemon (required by Testcontainers for PostgreSQL, Redis, RabbitMQ, and MinIO during `mvn verify`)
- For local cross-repo API caller verification: a sibling `Frontend_EUFrame_Next` checkout (or a custom path via `FRONTEND_REPO_DIR` / CLI argument) with frontend dependencies installed (`npm ci` so `node_modules/typescript` is present)

See [doc/development.md](doc/development.md) for architecture, database migration, and cross-repo contract conventions.

## Local CI Verification (Exact CI Parity)

Run these commands from the repository root before opening or updating a pull request. They match `.github/workflows/quality.yml` verbatim:

```sh
# 1. Build, Checkstyle (validate phase), unit tests, and Testcontainers integration tests
mvn -B --no-transfer-progress verify

# 2. Generate production CycloneDX Maven SBOM
mvn -B --no-transfer-progress org.cyclonedx:cyclonedx-maven-plugin:2.9.1:makeAggregateBom -DincludeTestScope=false

# 3. Verify dependency exposure assessment tests
node --test tools/dependency-exposure.test.mjs

# 4. Audit production Maven dependencies against OSV (run after verify + SBOM generation)
node tools/audit-maven-sbom.mjs

# 5. Verify branch-protection manifest and quality.yml workflow parity (offline)
node tools/check-branch-protection.mjs
node --test tools/check-branch-protection.test.mjs
```

### Cross-Repo API Caller Audit

When changing API routes, methods, response representations, or `doc/api/operations.tsv` / `doc/api/retired-routes.tsv`, run the static frontend caller audit from the repository root:

```sh
# Default: resolves sibling ../Frontend_EUFrame_Next checkout (requires frontend `npm ci`)
node tools/audit-api-callers.mjs

# Override via environment variable
FRONTEND_REPO_DIR=/path/to/Frontend_EUFrame_Next node tools/audit-api-callers.mjs

# Or pass the frontend repository path explicitly (highest precedence)
node tools/audit-api-callers.mjs /path/to/Frontend_EUFrame_Next
```

- Resolution order: CLI argument (`process.argv[2]`) -> `FRONTEND_REPO_DIR` -> `../Frontend_EUFrame_Next`.
- Prerequisite: the target frontend checkout must have dependencies installed (`npm ci` in `Frontend_EUFrame_Next`) so `node_modules/typescript` is available.
- This check is intentionally excluded from `lefthook.yml` so pre-commit hooks do not fail when a contributor does not have a sibling frontend checkout.

### Checkstyle

- Configured via `maven-checkstyle-plugin` 3.6.0 in `pom.xml` (`validate` phase) using `config/checkstyle/checkstyle.xml` (`includeTestSourceDirectory=true`, `violationSeverity=warning`).
- Fast local Checkstyle check without running the full test suite:

```sh
mvn -B --no-transfer-progress checkstyle:check
```

## Pre-Commit Guardrails (Lefthook)

This repository uses [Lefthook](https://github.com/evilmartians/lefthook) (`lefthook.yml`) for fast local pre-commit checks on Linux, macOS, and Windows:

- Runs `mvn -B --no-transfer-progress checkstyle:check` when staged `*.java` or `config/checkstyle/checkstyle.xml` files change.
- Runs `node --test tools/dependency-exposure.test.mjs` when staged `tools/**` or `config/dependency-exposure.json` files change.
- Runs `node tools/check-branch-protection.mjs` when staged `.github/rulesets/**`, `.github/workflows/quality.yml`, or `tools/check-branch-protection*.mjs` files change.
- Slow suites (such as full Testcontainers `mvn verify`) stay out of `pre-commit` and should be run before pushing/opening a PR.

Install hooks once after cloning:

```sh
lefthook install
```

Run the configured pre-commit checks manually at any time:

```sh
lefthook run pre-commit
```

## CI Workflows

- `.github/workflows/quality.yml`: Runs on `push` to `main`, `pull_request` (ignoring `stitch/pr-assets`), and manual `workflow_dispatch`. Uses PR-only concurrency cancellation so `main` builds are never canceled, caches the fingerprinted `euframe_next/minio-integration:<fingerprint>` Docker test image keyed on `euframe-storage-adapter/src/test/resources/minio/Dockerfile` and `euframe-testkit/src/main/resources/META-INF/euframe/middleware-images.properties` (falling back to a clean source build if the cached archive is missing or corrupt), writes dependency audit summaries to `$GITHUB_STEP_SUMMARY`, and uploads failure artifacts only with 3-day retention.
- `.github/workflows/api-contract-audit.yml`: Lightweight cross-repo API contract caller audit running on `pull_request` (ignoring `stitch/pr-assets`), `push` to `main`, weekly `schedule`, and `workflow_dispatch` (optional `frontend_ref`, defaulting to `main`). Because both `Backend_EUFrame_Next` and `Frontend_EUFrame_Next` are public repositories, it checks out `Frontend_EUFrame_Next` anonymously without requiring a token, sets up Node.js 24 (without Java, Maven, Docker, or Playwright), runs `tools/audit-api-callers.mjs`, uses PR-only concurrency cancellation, and writes audit metrics to `$GITHUB_STEP_SUMMARY`. Every non-Dependabot pull request runs the audit automatically; Dependabot pull requests are skipped with a passing summary (full verification runs on `push` to `main` after merge).
- `.github/workflows/browser-integration.yml`: Opt-in cross-repo browser integration workflow (`workflow_dispatch` only); scopes Nuxt service URL placeholders (`NUXT_API_PROXY_TARGET`, `NUXT_PUBLIC_API_BASE`, `NUXT_PUBLIC_WS_BASE`, `NUXT_PUBLIC_SITE_URL`) to the frontend `npm ci` step because `postinstall` (`nuxt prepare`) requires explicit service URLs in production mode without leaking placeholders into `LiveBrowserSmokeIT`, runs `tools/audit-api-callers.mjs` as a fail-fast gate right after `npm ci` and before installing Playwright Chromium and running `LiveBrowserSmokeIT`, and uploads failure/cancelled diagnostic evidence with 3-day retention.

## Branch Protection

Repository administrators should maintain an active GitHub `main` branch ruleset matching `.github/rulesets/main-protection.json` (targeting `~DEFAULT_BRANCH`, requiring pull requests before merge with `0` approving reviews so solo-maintainer workflows remain unblocked, blocking force pushes and branch deletion, and requiring the `build` GitHub Actions status check from `.github/workflows/quality.yml`):

```sh
# Offline manifest + workflow parity check (validates main-protection.json and build.needs in quality.yml)
node tools/check-branch-protection.mjs

# Live read-only parity check against the active GitHub ruleset (ruleset 31037257 / "Protect main")
node tools/check-branch-protection.mjs --live

# Apply the ruleset initially
gh api --method POST /repos/SliyRainbow/Backend_EUFrame_Next/rulesets --input .github/rulesets/main-protection.json

# Update an existing ruleset
gh api --method PUT /repos/SliyRainbow/Backend_EUFrame_Next/rulesets/<ruleset_id> --input .github/rulesets/main-protection.json
```
