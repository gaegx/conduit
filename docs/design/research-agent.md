# Research Agent (pipeline stage)

**Status:** implementing  
**Placement:** **independent service** [`services/research`](../../services/research) (own Maven project, not in `diploma-platform` reactor) + `platform-api` (orchestration)  
**Related:** [api-study-service.md](api-study-service.md) (historical I/O; superseded), [connector-artifact-trust.md](connector-artifact-trust.md), **[research-service-internals.md](research-service-internals.md)**

> Pipeline ownership and events live here. **Internal worker design** lives in [research-service-internals.md](research-service-internals.md).

---

## Product model

- User submits documentation (URL / paste / OpenAPI / GitHub) + intent → job is **queued** and runs **asynchronously**.
- Connector **pipeline is strictly sequential**: without successful Research, connector code/manifest **must not** be generated.
- Research is the **first engineering gate**, not a side wizard.

```mermaid
sequenceDiagram
  actor User
  participant UI
  participant Platform as platform_api
  participant Q as Redis_queue
  participant Study as research_service
  participant S3 as MinIO

  User->>UI: Docs plus intent
  UI->>Platform: Draft connector plus start pipeline
  Platform->>Platform: Stage RESEARCH RUNNING
  Platform->>Q: research.start
  Q->>Study: consume job
  Study->>S3: evidence plus research pack
  Study->>Platform: research.finished SUCCESS plus digests
  Platform->>Platform: RESEARCH success then AI_GENERATE
  Note over Platform: VALIDATE to DEPLOY unchanged after generate
  Platform-->>UI: SSE stage updates
```

---

## Pipeline stage order

```text
RESEARCH → AI_GENERATE → VALIDATE → AI_REVIEW → BUILD → SANDBOX → TEST
  → ANALYZE → QUALITY_GATES → APPROVAL → DEPLOY → RUNNING
```

| Stage | Role |
|-------|------|
| `RESEARCH` | Fetch / classify / extract / compose / critic → ApiModel + draft Manifest + evidence. Blocks everything after it. |
| `AI_GENERATE` | Consumes research result only; promotes Manifest into platform artifact store (later: JAVA_SDK codegen). **Forbidden** to invent API without research artifact. |
| Later stages | Same semantics as today. |

**YAML paste path (ops/fixtures):** version already has validated Manifest + `content_digest` and no pending `research_input` → `RESEARCH` is recorded `SUCCESS` immediately (pre-validated input), then pipeline continues as today.

**AI Builder path:** version carries `research_input` → `RESEARCH=RUNNING`, publish `research.start`; sandbox must not start until `RESEARCH=SUCCESS`.

---

## Ownership

| Component | Responsibility |
|-----------|----------------|
| `platform-api` | Pipeline state, SSE, approvals, connector versions, artifact SoT |
| `services/research` | Independent Research worker (Redis `research.start` → `research.finished`; sync `POST /api/study` on `:8084`) |
| MinIO | Evidence blobs + research pack (same stack as connector artifacts) |
| User GitHub | Export/import only — never deploy from live git HEAD |

`POST /api/study` remains a **sync helper** for dev/eval. Product path is research via pipeline.

---

## Worker internal stages

Полная машина стадий, gaps, pack и freeze-решения: **[research-service-internals.md](research-service-internals.md)**.

```text
ACQUIRE → CLASSIFY → DISCOVER → FETCH → NORMALIZE
  → EXTRACT_PARSE → MERGE → APPLY_ANSWERS → SELECT
  → GAP_CHECK → (NEEDS_INPUT stop | COMPOSE → CRITIC → PACK)
```

Reuse in `services/research`: deterministic OpenAPI parse / select / compose / critic; LLM docs extract; prompts under `prompts/research/`.

**Phase 1 (this cut):** OpenAPI + `docsText` + GitHub source; HTML `sourceUrl` fetch with SSRF guard; GapDetector + questionnaire; schema-validate ApiModel; research pack URI + digests. Compose `http` + `websocket` Manifest (WS runner — later).

**Phase 2 (out of cut):** web-search discovery, headless JS rendering, JAVA_SDK codegen inside `AI_GENERATE` (отдельный сервис/стадия).

### Invariants

1. Do not invent `baseUrl` / path / channel / params without evidence (or explicit user answer).
2. Secrets only via `secretRef` / `{{secrets.*}}`.
3. Critic hard-fail → no `SUCCESS` (no silent YAML).
4. Prefer citations (`evidenceId`) per selected operation when available.
5. `NEEDS_INPUT` hard-stops pipeline; max 3 clarification rounds; confidence threshold `0.7`.

---

## Event contract

Shared Redis streams: `platform.commands` / `platform.facts` (same as sandbox).

### Command `research.start`

`EventType.RESEARCH_START`, stage `RESEARCH`.

Payload:

```json
{
  "tenantId": null,
  "input": {
    "sourceUrl": null,
    "openapiUrl": null,
    "openapiInline": null,
    "docsText": null,
    "githubSource": null,
    "userIntent": "...",
    "paramsHints": {},
    "credentialsHints": {}
  }
}
```

Envelope already carries `connector_id`, `execution_id`, `version_id`.

### Fact `research.finished`

`EventType.RESEARCH_FINISHED`, stage `RESEARCH`.

```json
{
  "status": "SUCCESS | FAILED | NEEDS_INPUT",
  "resultUri": "s3://... or null",
  "apiModelDigest": "sha256:...",
  "manifestDigest": "sha256:...",
  "manifestYaml": "...",
  "apiModel": {},
  "warnings": [],
  "confidence": 0.0,
  "selectedOperationIds": [],
  "needsInput": null,
  "error": null
}
```

- `SUCCESS` → platform sets `RESEARCH=SUCCESS`, persists research digests/URI on version, runs `AI_GENERATE` promote, then proceeds toward sandbox.
- `FAILED` → `RESEARCH=FAILED`, execution `FAILED`; retry re-runs research (no skip).
- `NEEDS_INPUT` → **hard stop** (no Manifest promote / no `AI_GENERATE`); stage `WAITING`, execution `WAITING_INPUT`; UI answers; platform requeues job with merged answers + `priorResultUri`. See internals §5.

---

## Version fields (additive)

| Column | Meaning |
|--------|---------|
| `research_input_json` | Original study input (JSONB) |
| `research_status` | `PENDING` / `RUNNING` / `SUCCESS` / `FAILED` / `NEEDS_INPUT` |
| `research_result_uri` | Object storage URI for research pack |
| `research_api_model_digest` | Digest of ApiModel blob |
| `research_manifest_digest` | Digest of research Manifest YAML |

Platform remains SoT for deployable `content_digest` / `artifact_uri` after generate/validate.

---

## UI (follow-up in same backlog)

- “New from documentation” → submit → connector detail with pipeline strip; `RESEARCH` first, live SSE.
- `WAITING_INPUT` → pick OpenAPI URL / auth hint.
- Paste YAML remains for operators; AI Builder always goes through `RESEARCH`.

---

## Delivery checklist

1. This design doc + design README / research service updates
2. `PipelineStageName.RESEARCH` + event types + version columns + stage ordering
3. `services/research` Redis worker (consumer group `research`) — done (sync + consumer)
4. `platform-api` orchestration: start with RESEARCH; generate only after SUCCESS
5. Frontend submit + waiting-input
6. Golden docs path + e2e-smoke asserting RESEARCH before generate
