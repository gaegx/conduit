# Design package DoD — Manifest, API Study, SDK

## End-to-end storyboard (design-time)

```mermaid
sequenceDiagram
  actor User
  participant UI
  participant Platform as platform_api
  participant Study as research_service
  participant Runtime as sandbox_runtime

  User->>UI: Docs URL or paste plus intent
  UI->>Platform: Draft connector plus start pipeline
  Platform->>Study: research.start (Redis)
  Study->>Study: classify, fetch, extract/parse, compose, critic
  Study-->>Platform: research.finished SUCCESS
  Note over Platform: RESEARCH then AI_GENERATE then VALIDATE
  Platform->>Runtime: sandbox.start + trusted digest
  Runtime-->>Platform: sandbox facts + telemetry
  Platform-->>UI: SSE stage updates
```

Product path: **Research is pipeline stage 0** ([research-agent.md](research-agent.md)). `POST /api/study` remains a sync helper for eval. YAML paste still works for ops (RESEARCH auto-SUCCESS when Manifest already digested).

---

## Definition of Done (design package)

- [x] OpenWeather reference mapping doc
- [x] Hand OpenAPI fixture for Current Weather
- [x] ApiModel JSON Schema
- [x] Connector Manifest v1 YAML spec
- [x] Samples: `openweather-current.yaml`, `echo-rest.yaml`
- [x] API Study service design + I/O contract
- [x] Five system prompts (classify → select → extract → compose → critic)
- [x] Golden ApiModel + manifest + docs snippet fixtures
- [x] Connector SDK design doc
- [x] Java SPI skeleton in `modules/connector-sdk`
- [x] Connector artifact trust model (platform SoT + digest; GitHub export-only)
- [ ] Research Agent as pipeline stage ([research-agent.md](research-agent.md))
- [x] Research Service internals design freeze ([research-service-internals.md](research-service-internals.md))
- [x] Research JSON Schema pack ([schemas/README.md](../../schemas/README.md))
- [x] Manifest websocket source shape ([connector-manifest-v1.md](connector-manifest-v1.md))

---

## Follow-up implementation backlog

1. **YAML ingest in platform-api** — done.
2. **UI** — YAML paste done (echo sample); optional OpenWeather sample polish.
3. **OpenAPI parser** — done in `services/research` (`OpenApiToApiModelParser`).
4. **Research service** — independent Compose service on `:8084` (`services/research`): Redis worker + sync `POST /api/study`. Docs path needs OpenRouter (`APP_LLM_*`).
5. **Research Agent (pipeline)** — in progress: independent service [`services/research`](../../services/research) (Redis worker + sync API); platform orchestration + UI still to wire (see [research-agent.md](research-agent.md)).
6. **Eval harness** — parser + pipeline unit tests; expand golden-file diffs / prompt snapshots; async research golden.
7. **SDK emitters + ManifestHttpConnector** — done (`ManifestHttpConnector` + runner).
8. **Replace busybox** — done (`diploma/connector-runner:local`).
9. **Secrets** — done (`SECRET_*` env forwarded into containers).
10. **Stdout → telemetry** — done (`ConnectorLogTelemetryBridge`).
11. **UI Research / Study flow** — submit docs → pipeline RESEARCH strip (SSE); waiting-input; paste YAML remains for ops.
12. **Artifact trust impl** — done: MinIO/S3 + local store, `content_digest` / `artifact_uri`, runtime digest verify, `POST .../export|import/github` (see [connector-artifact-trust.md](connector-artifact-trust.md)).
13. **JAVA_SDK publish** — implement `JavaSdkPackageBuilder` + registry digest when codegen is ready (only after RESEARCH SUCCESS).
14. **project-context MCP** — enable server and save ADR: platform SoT + GitHub export-only.

---

## Note

`project-context` MCP tools are not available in the current Cursor session; design lives in-repo under `docs/design/`.
