# Task 4 Report: Connector CRUD + Ready Manifest

## Status

Implemented Connector CRUD for `platform-api` on branch `feature/mvp-phase1`.

## Base

Verified starting `HEAD` before implementation:

```text
d07caa5b95397288cbdf157874d927d2e142afef
```

## Changes

- Added authenticated `POST /api/connectors`, `GET /api/connectors`, and `GET /api/connectors/{id}`.
- Added JDBC-backed connector persistence using existing `connectors` and `connector_versions` Flyway V1 tables.
- Create inserts connector plus version `1` with status `CREATED` and immutable manifest JSONB.
- Added manifest transport validation for `http`, `websocket`, and `webhook`.
- Added sample ready manifest at `modules/platform-api/src/main/resources/manifests/echo-rest.json`.
- Added `ConnectorIT` using JWT login before connector requests.

## TDD Evidence

- First ran `ConnectorIT` before implementation and confirmed expected failure: `POST /api/connectors` returned `404 NOT_FOUND`.
- Implemented minimal production code after the failing test.
- Re-ran focused and full module tests successfully.

## Tests

```text
$env:TEMP\apache-maven-3.9.6\bin\mvn.cmd -pl modules/platform-api -Dtest=ConnectorIT test
Tests run: 2, Failures: 0, Errors: 0, Skipped: 0
BUILD SUCCESS

$env:TEMP\apache-maven-3.9.6\bin\mvn.cmd -pl modules/platform-api test
Tests run: 3, Failures: 0, Errors: 0, Skipped: 0
BUILD SUCCESS
```

## Concerns

- The `project-context` MCP namespace was unavailable during the task, so no saved project decisions could be loaded.
- Test output includes existing JDK/Mockito dynamic agent warnings from the current dependency setup.
