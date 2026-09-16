# MVP Phase 1 — Architecture Design

**Date:** 2026-09-14  
**Status:** approved (discussion)  
**Scope:** почти весь `phase1.md` по фичам, 3 толстых сервиса, без микросервисного зоопарка  
**Goal:** проверить теорию (connector → pipeline → sandbox → metrics → deploy), не гнаться за скоростью и «идеальной» архитектурой

Связанные артефакты:
- Концепт: `idea.md`, `phase1.md`
- Архитектурная схема: `Безымянный-2026-06-11-1728.excalidraw`
- Use-case / sequence: `mvp-diagrams.md`

---

## 1. Product slice (MVP v1)

### In scope
- Connector CRUD + versioning
- Pipeline (Jenkins-like UI): stages, logs, status, artifacts refs
- Готовый манифест / шаблон connector (без AI codegen в v1)
- Sandbox execution + Production execution в **одном** runtime (режимы)
- Metrics / events → analytics → ClickHouse
- Approve → Deploy → Rollback
- Quality gates (простые пороги по result_json)
- Resource limits (базовые, внутри runtime)

### Out of scope (явно позже)
- AI Connector Builder как отдельный сервис / полный feedback loop codegen
- AI Research, multi-agent, Judge, Decision Engine
- Kafka (замена Redis Streams позже)
- Отдельный production worker pool
- Adaptive Resource Manager «как в phase1.md» целиком
- Connector Marketplace, Agent Laboratory

---

## 2. Services (3 monoliths)

| Service | Role | Owns | Does not |
|---------|------|------|----------|
| **platform-api** | Control plane | REST/SSE, auth, connectors, versions, **pipeline orchestration**, approvals, deploy/rollback commands, **Postgres** | run connector code, write high-volume telemetry |
| **sandbox-runtime** | Data plane | SANDBOX + PRODUCTION instances, build/start/stop/tests, local instance state DB, emit facts + telemetry | pipeline business stages, LLM, approve |
| **analytics** | Telemetry plane | ingest events, **ClickHouse**, aggregates, metrics API | start sandboxes, orchestrate pipeline |

Modules that stay *inside* these services (not separate deploys): Connector Manager, Pipeline Engine, Metrics Collector, basic Resource Manager, (later) AI Builder.

---

## 3. Data stores

| Store | Owner | Contents |
|-------|-------|----------|
| **PostgreSQL** | platform-api | connectors, versions, configs, `pipeline_execution`, `pipeline_stage`, approvals, deployments — **source of truth for Pipeline UI** |
| **Local DB** | sandbox-runtime | instance_id, version ref, mode, container/process id, heartbeat — no pipeline stage duplication |
| **ClickHouse** | analytics | metrics, events, resource usage, execution history telemetry, AI usage (later) |
| **Redis Streams** | shared bus | commands + facts (+ telemetry); later swap to Kafka with same envelope |

---

## 4. Pipeline UI — data contract

1. **Snapshot:** `GET /api/connectors/{id}/pipeline` → execution + stages from Postgres  
2. **Live:** `SSE /api/executions/{id}/stream` → `stage.updated`, `log.append`, `execution.finished`  
3. **Charts:** analytics/ClickHouse by `execution_id` + `stage` — never used as current stage status  

Rule: runtime emits **facts**; only **platform-api** maps them to `pipeline_stage` and pushes SSE.

### Minimal tables

```text
pipeline_execution
  id, connector_id, version_id, status, current_stage, created_at, finished_at

pipeline_stage
  execution_id, name, status, started_at, finished_at, duration_ms,
  error_summary, result_json, artifact_refs[], log_ref
```

### Stages → who writes status

| Stage | Writer | Source |
|-------|--------|--------|
| AI_GENERATE | platform-api | MVP: ready manifest |
| VALIDATE | platform-api | local validation |
| BUILD | platform-api | runtime facts |
| SANDBOX | platform-api | runtime facts |
| TEST | platform-api | runtime facts |
| ANALYZE | platform-api | analytics query / local |
| AI_REVIEW | platform-api | MVP skip/stub |
| QUALITY_GATES | platform-api | thresholds on result_json |
| APPROVAL | platform-api | user action |
| DEPLOY / RUNNING | platform-api | runtime facts |

---

## 5. Messaging

### Envelope

```json
{
  "event_id": "uuid",
  "type": "sandbox.progress",
  "connector_id": "...",
  "execution_id": "...",
  "version_id": "...",
  "stage": "SANDBOX",
  "ts": "ISO-8601",
  "payload": {}
}
```

### Commands (platform-api → runtime)
`sandbox.start`, `tests.run`, `deploy`, `stop`, `rollback`

### Facts (runtime → platform-api + analytics)
`sandbox.started`, `sandbox.progress`, `sandbox.finished`, `sandbox.failed`,  
`deploy.finished`, `rollback.finished`, `telemetry.metric`, `telemetry.event`

Why Streams (not pub/sub): commands must not be lost if runtime is briefly down.

---

## 6. Runtime modes

One service, two modes:
- **SANDBOX** — isolated, allowlist, short TTL, pipeline path  
- **PRODUCTION** — long-running after approve/deploy  

Same SDK/execution framework; different limits and lifecycle.

---

## 7. Main flows

Documented with Mermaid in `mvp-diagrams.md`:
1. Use cases  
2. Create connector + pipeline happy path  
3. Pipeline UI data path  
4. Approve → Deploy PRODUCTION  
5. Rollback  

---

## 8. Non-goals / risks accepted for MVP

- Soft isolation first is OK if Docker is heavy; prefer Docker when feasible for AI-generated code later  
- Analytics may receive “all events”; filter/enrich later  
- No HA / multi-tenant hard isolation yet  

---

## 9. Success criteria

User can:
1. Create connector from ready manifest via UI  
2. Run full pipeline and see live stages (SSE)  
3. Get sandbox events + metrics in UI  
4. Approve → deploy PRODUCTION  
5. Rollback to previous version  

Without: AI auto-codegen, Kafka, multi-agent intelligence.

---

## 10. Tech stack (locked)

| Layer | Choice |
|-------|--------|
| Backend (all 3 services) | **Java 21 + Spring Boot 3** |
| Build | **Maven** (multi-module) |
| Frontend | React + TypeScript + Vite |
| DB | PostgreSQL 16 |
| Migrations | **Flyway** (platform-api / Postgres) |
| Auth | **JWT** (Spring Security) |
| Queue | Redis 7 Streams |
| Analytics store | ClickHouse |
| Sandbox isolation | **Docker** (container per connector instance) |
| Local orchestration | Docker Compose |
| Tests | **Testcontainers** (Postgres, Redis, ClickHouse, Docker-in-tests as needed) |
| API contract | OpenAPI 3 |

### Notes
- **Flyway:** schema only for Postgres in `platform-api` (+ optional small schema for runtime local state if not ephemeral).
- **JWT:** access token for SPA → `platform-api`; service-to-service via queue remains internal (no user JWT to runtime).
- **Testcontainers:** integration tests for API + streams + sandbox smoke; keep unit tests free of containers.

## 11. Next step

Implementation plan: `docs/superpowers/plans/2026-09-16-mvp-phase1-implementation.md`
