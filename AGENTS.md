# AGENTS.md

Guidelines and local verification commands for contributors and coding agents working in `Backend_EUFrame_Next`.

## Prerequisites

- Java 21 (Temurin) and Apache Maven
- Node.js 22+ (for SBOM/OSV dependency audit scripts in `tools/`)
- Running Docker daemon (required by Testcontainers for PostgreSQL, Redis, RabbitMQ, and MinIO during `mvn verify`)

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
```

### Checkstyle

- Configured via `maven-checkstyle-plugin` 3.6.0 in `pom.xml` (`validate` phase) using `config/checkstyle/checkstyle.xml` (`includeTestSourceDirectory=true`, `violationSeverity=warning`).
- Fast local Checkstyle check without running the full test suite:

```sh
mvn -B --no-transfer-progress checkstyle:check
```

## Pre-Commit Guardrails (Lefthook)

This repository uses [Lefthook](https://github.com/evilmartians/lefthook) (`lefthook.yml`) for fast local pre-commit checks on Linux, macOS, and Windows:

- Runs `mvn -B --no-transfer-progress checkstyle:check` when staged `*.java` or `config/checkstyle/checkstyle.xml` files change.
- Runs `node --test tools/dependency-exposure.test.mjs` when staged `tools/**` files change.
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

- `.github/workflows/quality.yml`: Runs on `push` to `main`, `pull_request` (ignoring `stitch/pr-assets`), and manual `workflow_dispatch`. Uses PR-only concurrency cancellation so `main` builds are never canceled, writes dependency audit summaries to `$GITHUB_STEP_SUMMARY`, and uploads failure artifacts only with 3-day retention.
- `.github/workflows/browser-integration.yml`: Opt-in cross-repo browser integration workflow (`workflow_dispatch` only); uploads failure/cancelled diagnostic evidence with 3-day retention.
