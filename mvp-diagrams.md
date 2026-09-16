# MVP Phase 1 — Use Case & Sequence

Стек: `client` → `platform-api` → Redis Streams → `sandbox-runtime` → `analytics` (ClickHouse).  
Pipeline SoT = Postgres в `platform-api`. UI pipeline = GET snapshot + SSE.

---

## 1. Use Case Diagram

```mermaid
flowchart LR
  User((User / Client))

  subgraph Platform["platform-api"]
    UC1[Создать connector]
    UC2[Запустить pipeline]
    UC3[Смотреть pipeline live]
    UC4[Approve / Reject]
    UC5[Deploy / Stop / Rollback]
    UC6[Смотреть metrics / events]
  end

  subgraph Runtime["sandbox-runtime"]
    UC7[Запустить SANDBOX]
    UC8[Запустить PRODUCTION]
    UC9[Собрать facts + telemetry]
  end

  subgraph Analytics["analytics"]
    UC10[Писать telemetry в ClickHouse]
    UC11[Отдать metrics API]
  end

  User --> UC1
  User --> UC2
  User --> UC3
  User --> UC4
  User --> UC5
  User --> UC6

  UC1 --> UC2
  UC2 --> UC7
  UC7 --> UC9
  UC9 --> UC10
  UC3 -.->|SSE / GET| UC2
  UC4 --> UC5
  UC5 --> UC8
  UC8 --> UC9
  UC6 --> UC11
  UC11 --> UC10
```

**MVP v1 (без AI Builder):** connector создаётся из **готового манифеста/шаблона**, не через LLM.

---

## 2. Sequence — создать connector и прогнать pipeline (happy path)

```mermaid
sequenceDiagram
  autonumber
  actor User
  participant UI as Client SPA
  participant API as platform-api
  participant PG as Postgres
  participant Q as Redis Streams
  participant RT as sandbox-runtime
  participant AN as analytics
  participant CH as ClickHouse

  User->>UI: Create connector (manifest)
  UI->>API: POST /api/connectors
  API->>PG: save connector + version
  API-->>UI: connectorId

  User->>UI: Start pipeline
  UI->>API: POST .../pipeline/start
  API->>PG: create pipeline_execution<br/>stages = PENDING
  API->>PG: AI_GENERATE/VALIDATE = SUCCESS<br/>(MVP: ready manifest)
  API->>Q: XADD commands<br/>sandbox.start (mode=SANDBOX)

  UI->>API: GET .../pipeline
  API->>PG: load execution + stages
  API-->>UI: snapshot

  UI->>API: SSE .../executions/{id}/stream

  Q->>RT: sandbox.start
  RT->>RT: create instance (SANDBOX)
  RT->>Q: XADD facts sandbox.started
  Q->>API: sandbox.started
  API->>PG: stage BUILD/SANDBOX = RUNNING
  API-->>UI: SSE stage.updated

  loop progress
    RT->>Q: sandbox.progress (+ log chunks)
    Q->>API: progress
    API->>PG: update stage / log_ref
    API-->>UI: SSE log.append / stage.updated
    RT->>Q: telemetry events
    Q->>AN: all events (envelope)
    AN->>CH: insert metrics/events
  end

  RT->>Q: sandbox.finished (result)
  Q->>API: finished
  API->>PG: SANDBOX/TEST = SUCCESS<br/>result_json
  API-->>UI: SSE stage.updated

  Note over API,PG: QUALITY_GATES → WAITING_APPROVAL
  API-->>UI: SSE execution.waiting_approval
```

---

## 3. Sequence — как UI рисует Pipeline

```mermaid
sequenceDiagram
  autonumber
  actor User
  participant UI as Client SPA
  participant API as platform-api
  participant PG as Postgres
  participant AN as analytics

  User->>UI: Open Connector → Pipeline
  UI->>API: GET /api/connectors/{id}/pipeline
  API->>PG: execution + stages
  API-->>UI: snapshot (status, timeline, errors)

  UI->>API: SSE /api/executions/{id}/stream
  Note over UI,API: stage.updated, log.append,<br/>execution.finished

  opt открыл вкладку Metrics
    UI->>API: GET metrics (proxy) или AN
    API->>AN: GET ...?execution_id=&stage=
    AN-->>UI: charts (не status pipeline)
  end

  Note over UI: Полоска pipeline = только Postgres/SSE.<br/>ClickHouse = графики, не current stage.
```

---

## 4. Sequence — Approve → Deploy (PRODUCTION)

```mermaid
sequenceDiagram
  autonumber
  actor User
  participant UI as Client SPA
  participant API as platform-api
  participant PG as Postgres
  participant Q as Redis Streams
  participant RT as sandbox-runtime
  participant AN as analytics

  User->>UI: Approve
  UI->>API: POST .../approve
  API->>PG: APPROVAL = SUCCESS<br/>execution → DEPLOYING

  API->>Q: XADD commands deploy<br/>(mode=PRODUCTION, versionId)
  Q->>RT: deploy
  RT->>RT: stop old PROD if any<br/>start new instance PRODUCTION
  RT->>Q: facts deploy.started / progress
  Q->>API: progress
  API->>PG: DEPLOY = RUNNING
  API-->>UI: SSE stage.updated

  RT->>Q: deploy.finished
  Q->>API: finished
  API->>PG: DEPLOY/RUNNING = SUCCESS<br/>deployment record
  API-->>UI: SSE execution.finished

  RT->>Q: telemetry (ongoing)
  Q->>AN: events → ClickHouse
```

---

## 5. Sequence — Rollback

```mermaid
sequenceDiagram
  autonumber
  actor User
  participant UI as Client SPA
  participant API as platform-api
  participant PG as Postgres
  participant Q as Redis Streams
  participant RT as sandbox-runtime

  User->>UI: Rollback to v2
  UI->>API: POST .../rollback {versionId: v2}
  API->>PG: mark rollback started
  API->>Q: XADD rollback {to: v2}
  Q->>RT: rollback
  RT->>RT: stop v3 PRODUCTION<br/>start v2 PRODUCTION
  RT->>Q: rollback.finished
  Q->>API: finished
  API->>PG: v3 STOPPED, v2 RUNNING<br/>pipeline history entry
  API-->>UI: SSE + snapshot refresh
```

---

## 6. Event envelope (для очереди → analytics)

```text
{
  "event_id": "uuid",
  "type": "sandbox.progress | sandbox.finished | telemetry.metric | ...",
  "connector_id": "...",
  "execution_id": "...",
  "version_id": "...",
  "stage": "SANDBOX | BUILD | TEST | DEPLOY | null",
  "ts": "ISO-8601",
  "payload": { }
}
```

### Commands (platform-api → runtime)
| type | смысл |
|------|--------|
| `sandbox.start` | поднять SANDBOX для pipeline |
| `tests.run` | прогон тестов в sandbox |
| `deploy` | PRODUCTION start |
| `stop` | остановить instance |
| `rollback` | вернуть предыдущую version |

### Facts (runtime → platform-api + analytics)
| type | смысл |
|------|--------|
| `sandbox.started` | instance up |
| `sandbox.progress` | % / logs / partial result |
| `sandbox.finished` | ok + result |
| `sandbox.failed` | error |
| `deploy.finished` / `rollback.finished` | итог |
| `telemetry.metric` / `telemetry.event` | в ClickHouse |

---

## 7. Pipeline stages → кто пишет в Postgres

| Stage | Кто обновляет status | Источник |
|-------|----------------------|----------|
| AI_GENERATE | platform-api | MVP: готовый манифест |
| VALIDATE | platform-api | локальная валидация |
| BUILD | platform-api | facts от runtime |
| SANDBOX | platform-api | facts от runtime |
| TEST | platform-api | facts от runtime |
| ANALYZE | platform-api | query analytics / локально |
| AI_REVIEW | platform-api | MVP: skip или stub |
| QUALITY_GATES | platform-api | пороги по result_json |
| APPROVAL | platform-api | действие User |
| DEPLOY | platform-api | facts от runtime |
| RUNNING | platform-api | deploy.finished |
