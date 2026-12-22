# Connector manifest edit

**Date:** 2026-12-20  
**Status:** approved in discussion, awaiting spec review  
**Scope:** edit the stored Connector Manifest v1 YAML and save it as a new version

## Goal

An operator can fix a connector after research without creating a new connector. The ExchangeRate case is the motivating example: the saved URL still contains `{base_code}`, and the operator needs to replace it with a real value or a `{{params.*}}` placeholder.

## Decisions

- Settings gets a full YAML editor for the latest version.
- Save creates a new version and does not start the pipeline.
- Save is allowed while a pipeline is running and while a runner is live. The live runner keeps the previous digest.
- `metadata.id` must stay the same as the connector already stored.
- `paramsHints` from the previous version are copied onto the new version.
- Identical YAML does not create another version.
- A URL that still contains an OpenAPI path template such as `{base_code}` is accepted by save. Sandbox fails later until the operator puts a real value or `{{params.name}}` in the URL.

## Architecture

`POST /api/connectors/{id}/manifest` accepts `{ "manifestYaml": "..." }`.

The server:

1. Requires the connector owner.
2. Parses YAML and validates Connector Manifest v1 with the same validator used at create time.
3. Rejects a changed or missing `metadata.id`.
4. Canonicalizes YAML and computes `sha256` digest.
5. If the digest equals the latest version digest, returns the current connector and creates nothing.
6. Otherwise allocates the next version as `packageKind=MANIFEST` and `researchStatus=SUCCESS`, stores the artifact, and copies `paramsHints` from the previous version's `research_input_json`.
7. Does not stop the current runner and does not start a pipeline.

Secrets stay on the connector, not on the version. Starting the pipeline uses the latest version. Because research status is `SUCCESS`, a manually saved version skips research even when a `{{params.*}}` placeholder has no copied hint, and even when an Open-Meteo field map would otherwise look stale. Missing runtime params fail in the runner as `Missing param: {name}`.

GitHub export continues to read the latest verified digest. A research draft without a verified manifest still cannot be exported until a verified version exists.

## Interface

The Settings manifest block becomes an editor:

- It loads the latest version YAML. A research draft with no usable YAML opens empty so the operator can paste a manifest.
- Save is labeled as saving the manifest.
- The hint says save creates a new version, and validation plus sandbox start only after the operator starts the pipeline.
- After save, the page shows the new version number and digest.
- A validation error stays next to the editor and the typed YAML remains.
- Secrets, versions, GitHub, and stop stay as they are.
- Overview and the connector list may show the latest saved version while the live runner still executes the previously approved digest, until the new version is approved.

English and Russian both get the new labels.

## Errors

| Case | Result |
| --- | --- |
| Empty or invalid YAML | 400, nothing saved |
| Manifest fails v1 validation | 400, nothing saved |
| `metadata.id` changed | 400, nothing saved |
| Plaintext secret in the manifest | 400, same validator rule as create |
| Connector missing or not owned | 404 |
| YAML identical to the latest saved version | 200, no new version |
| Path template `{name}` left in the URL | Save succeeds; sandbox fails later |

## Testing

- API test: save creates the next version, stores a new digest, copies `paramsHints`, and does not create a pipeline execution.
- API test: saving the same YAML again does not increase the version number.
- API test: invalid YAML and a changed `metadata.id` return 400.
- API test: starting the pipeline after a manual save does not re-enter research.
- UI test or focused client test: the settings editor submits YAML and surfaces a validation error without clearing the text.

## Out of scope

- Structured form for URL, query, interval, and field map.
- In-place mutation of the current version.
- Automatic pipeline start or runner stop on save.
- Substituting OpenAPI path templates `{name}` at runtime.
- Editing secrets from the manifest editor.
