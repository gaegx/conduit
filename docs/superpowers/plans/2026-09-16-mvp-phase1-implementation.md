# MVP Phase 1 Connector Platform — Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Ship a working MVP where a user creates a connector from a ready manifest, runs a Jenkins-like pipeline with live SSE, executes the connector in Docker (SANDBOX then PRODUCTION), stores telemetry in ClickHouse, and can approve / deploy / rollback.

**Architecture:** Three Spring Boot monoliths (`platform-api`, `sandbox-runtime`, `analytics`) plus a React SPA. Commands/facts travel on Redis Streams with a shared envelope. Postgres in `platform-api` is the pipeline source of truth; ClickHouse holds metrics/events; Docker isolates each connector instance.

**Tech Stack:** Java 21, Spring Boot 3, Maven multi-module, PostgreSQL 16 + Flyway, Redis 7 Streams, ClickHouse, Docker, JWT (Spring Security), Testcontainers, React + TypeScript + Vite, OpenAPI 3, Docker Compose.

## Global Constraints

- Spec: `docs/superpowers/specs/2026-09-14-mvp-phase1-architecture-design.md`
- Diagrams: `mvp-diagrams.md`, Excalidraw architecture file
- No AI Connector Builder in v1 — ready YAML/JSON manifest only
- No Kafka — Redis Streams only
- No user JWT forwarded to runtime — queue is internal
- Pipeline UI reads only Postgres + SSE from `platform-api`, never ClickHouse for current stage
- YAGNI: skip adaptive resource manager, marketplace, multi-agent
- TDD where practical; every task ends with a passing test and a commit
- Package root: `com.diploma.platform`
- Java 21, Spring Boot `3.4.x` (or latest 3.4 patch at scaffold time)

---

## File structure (lock-in)

```text
diploma/
├── pom.xml                          # parent
├── docker-compose.yml               # postgres, redis, clickhouse
├── modules/
│   ├── common-events/               # envelope, command/fact types, Jackson DTOs
│   ├── connector-sdk/               # DataConnector SPI (minimal)
│   ├── platform-api/
│   ├── sandbox-runtime/
│   └── analytics/
├── frontend/                        # Vite React TS
└── docs/superpowers/...
```

**Maven modules**
| Module | Responsibility |
|--------|----------------|
| `common-events` | `EventEnvelope`, command/fact enums, JSON serde helpers |
| `connector-sdk` | `DataConnector`, `ConnectorContext`, `ConnectorStatus` |
| `platform-api` | REST, JWT, Flyway, pipeline orchestration, Redis publish/consume facts, SSE |
| `sandbox-runtime` | Consume commands, Docker lifecycle, emit facts/telemetry, local instance table |
| `analytics` | Consume all events → ClickHouse; metrics query API |
| `frontend` | Auth, connectors list/detail, pipeline strip, metrics charts |

---

### Task 1: Monorepo skeleton + Docker Compose infra

**Files:**
- Create: `pom.xml`
- Create: `modules/common-events/pom.xml`
- Create: `modules/connector-sdk/pom.xml`
- Create: `modules/platform-api/pom.xml`
- Create: `modules/sandbox-runtime/pom.xml`
- Create: `modules/analytics/pom.xml`
- Create: `docker-compose.yml`
- Create: `README.md` (run instructions only)

**Interfaces:**
- Consumes: none
- Produces: buildable empty multi-module reactor; Compose services `postgres:5432`, `redis:6379`, `clickhouse:8123`

- [ ] **Step 1: Write parent POM and empty modules**

Parent `pom.xml` packaging `pom`, modules listed above, `java.version=21`, Spring Boot parent `3.4.x`, dependencyManagement for spring-boot, lettuce, flyway, testcontainers BOM.

Each service module: `spring-boot-starter-web`, `spring-boot-starter-test`, main class:
`com.diploma.platform.<svc>.Application` with empty `@SpringBootApplication`.

- [ ] **Step 2: Add docker-compose.yml**

```yaml
services:
  postgres:
    image: postgres:16
    environment:
      POSTGRES_USER: platform
      POSTGRES_PASSWORD: platform
      POSTGRES_DB: platform
    ports: ["5432:5432"]
  redis:
    image: redis:7
    ports: ["6379:6379"]
  clickhouse:
    image: clickhouse/clickhouse-server:24.8
    ports: ["8123:8123", "9000:9000"]
```

- [ ] **Step 3: Verify build**

Run: `mvn -q -DskipTests package`  
Expected: BUILD SUCCESS for all modules

Run: `docker compose up -d`  
Expected: three healthy containers (`docker compose ps`)

- [ ] **Step 4: Commit**

```bash
git add pom.xml modules docker-compose.yml README.md
git commit -m "chore: scaffold Maven multi-module and Compose infra"
```

---

### Task 2: `common-events` envelope + serde tests

**Files:**
- Create: `modules/common-events/src/main/java/com/diploma/platform/events/EventEnvelope.java`
- Create: `modules/common-events/src/main/java/com/diploma/platform/events/EventType.java`
- Create: `modules/common-events/src/main/java/com/diploma/platform/events/PipelineStageName.java`
- Create: `modules/common-events/src/test/java/com/diploma/platform/events/EventEnvelopeSerdeTest.java`

**Interfaces:**
- Consumes: none
- Produces:
  - `record EventEnvelope(String eventId, EventType type, String connectorId, String executionId, String versionId, PipelineStageName stage, Instant ts, JsonNode payload)`
  - `enum EventType { SANDBOX_START, TESTS_RUN, DEPLOY, STOP, ROLLBACK, SANDBOX_STARTED, SANDBOX_PROGRESS, SANDBOX_FINISHED, SANDBOX_FAILED, DEPLOY_FINISHED, ROLLBACK_FINISHED, TELEMETRY_METRIC, TELEMETRY_EVENT }`
  - `enum PipelineStageName { AI_GENERATE, VALIDATE, BUILD, SANDBOX, TEST, ANALYZE, AI_REVIEW, QUALITY_GATES, APPROVAL, DEPLOY, RUNNING }`
  - Jackson `ObjectMapper` module or static `EventEnvelopeJson` with `toJson` / `fromJson`

- [ ] **Step 1: Write failing serde test**

```java
@Test
void roundTripsEnvelope() {
  var env = new EventEnvelope(
      UUID.randomUUID().toString(),
      EventType.SANDBOX_START,
      "conn-1", "exec-1", "ver-1",
      PipelineStageName.SANDBOX,
      Instant.parse("2026-09-14T12:00:00Z"),
      objectMapper.readTree("{\"mode\":\"SANDBOX\"}")
  );
  String json = EventEnvelopeJson.toJson(env);
  EventEnvelope back = EventEnvelopeJson.fromJson(json);
  assertThat(back.type()).isEqualTo(EventType.SANDBOX_START);
  assertThat(back.payload().get("mode").asText()).isEqualTo("SANDBOX");
}
```

- [ ] **Step 2: Run test — expect fail**

Run: `mvn -pl modules/common-events test -Dtest=EventEnvelopeSerdeTest`  
Expected: compilation failure or test fail (types missing)

- [ ] **Step 3: Implement types + JSON helpers**

Wire Jackson `JavaTimeModule`, serialize enums as strings matching Redis contract (`sandbox.start` ↔ map via `@JsonValue` / `@JsonCreator` on `EventType`).

Mapping table (store on enum):
| Enum | Wire value |
|------|------------|
| SANDBOX_START | `sandbox.start` |
| SANDBOX_PROGRESS | `sandbox.progress` |
| … | as in spec |

- [ ] **Step 4: Run test — expect pass**

Run: `mvn -pl modules/common-events test`  
Expected: PASS

- [ ] **Step 5: Commit**

```bash
git add modules/common-events
git commit -m "feat: add shared event envelope for Redis Streams"
```

---

### Task 3: platform-api — Flyway schema + JWT auth

**Files:**
- Create: `modules/platform-api/src/main/resources/db/migration/V1__init.sql`
- Create: `modules/platform-api/src/main/java/.../security/SecurityConfig.java`
- Create: `modules/platform-api/src/main/java/.../security/JwtService.java`
- Create: `modules/platform-api/src/main/java/.../auth/AuthController.java`
- Create: `modules/platform-api/src/test/java/.../auth/AuthIT.java`
- Modify: `modules/platform-api/src/main/resources/application.yml`
- Modify: `modules/platform-api/pom.xml` (flyway, security, oauth2-resource-server or jjwt, postgresql, testcontainers)

**Interfaces:**
- Consumes: Postgres from Compose
- Produces:
  - `POST /api/auth/login` `{username,password}` → `{accessToken}`
  - MVP users: single user `admin` / `admin` from config (no full user table yet) OR `users` table in V1
  - Flyway tables: `users`, `connectors`, `connector_versions`, `pipeline_executions`, `pipeline_stages`, `deployments`

- [ ] **Step 1: Write V1 migration**

```sql
CREATE TABLE users (
  id UUID PRIMARY KEY,
  username VARCHAR(64) UNIQUE NOT NULL,
  password_hash VARCHAR(100) NOT NULL
);

CREATE TABLE connectors (
  id UUID PRIMARY KEY,
  name VARCHAR(128) NOT NULL,
  created_by UUID REFERENCES users(id),
  created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE TABLE connector_versions (
  id UUID PRIMARY KEY,
  connector_id UUID NOT NULL REFERENCES connectors(id),
  version_number INT NOT NULL,
  manifest_json JSONB NOT NULL,
  status VARCHAR(32) NOT NULL,
  immutable BOOLEAN NOT NULL DEFAULT true,
  created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
  UNIQUE(connector_id, version_number)
);

CREATE TABLE pipeline_executions (
  id UUID PRIMARY KEY,
  connector_id UUID NOT NULL REFERENCES connectors(id),
  version_id UUID NOT NULL REFERENCES connector_versions(id),
  status VARCHAR(32) NOT NULL,
  current_stage VARCHAR(32),
  created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
  finished_at TIMESTAMPTZ
);

CREATE TABLE pipeline_stages (
  id UUID PRIMARY KEY,
  execution_id UUID NOT NULL REFERENCES pipeline_executions(id),
  name VARCHAR(32) NOT NULL,
  status VARCHAR(32) NOT NULL,
  started_at TIMESTAMPTZ,
  finished_at TIMESTAMPTZ,
  duration_ms BIGINT,
  error_summary TEXT,
  result_json JSONB,
  artifact_refs JSONB,
  log_ref TEXT,
  UNIQUE(execution_id, name)
);

CREATE TABLE deployments (
  id UUID PRIMARY KEY,
  connector_id UUID NOT NULL,
  version_id UUID NOT NULL,
  status VARCHAR(32) NOT NULL,
  created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
```

- [ ] **Step 2: Write AuthIT with Testcontainers Postgres**

```java
@SpringBootTest(webEnvironment = RANDOM_PORT)
@Testcontainers
class AuthIT {
  @Container static PostgreSQLContainer<?> PG = new PostgreSQLContainer<>("postgres:16");

  @Test
  void loginReturnsJwt() {
    // DynamicPropertySource wires datasource to PG
    var token = rest.post("/api/auth/login", Map.of("username","admin","password","admin"))
        .body(Map.class).get("accessToken");
    assertThat(token).isNotBlank();
  }
}
```

- [ ] **Step 3: Run — expect fail**

Run: `mvn -pl modules/platform-api -am test -Dtest=AuthIT`  
Expected: fail (endpoint/security missing)

- [ ] **Step 4: Implement JWT + SecurityConfig + seed admin via Flyway `V1.1` or `ApplicationRunner`**

HS256 secret from `app.jwt.secret` (min 256-bit). Stateless session. Permit `/api/auth/login`, protect `/api/**`.

- [ ] **Step 5: Run AuthIT — PASS**

- [ ] **Step 6: Commit**

```bash
git add modules/platform-api
git commit -m "feat(platform-api): Flyway schema and JWT login"
```

---

### Task 4: Connector CRUD + ready manifest

**Files:**
- Create: `.../connector/ConnectorController.java`
- Create: `.../connector/ConnectorService.java`
- Create: `.../connector/ConnectorRepository.java` (Spring Data JDBC or JPA)
- Create: `.../connector/CreateConnectorRequest.java`
- Create: `modules/platform-api/src/test/java/.../connector/ConnectorIT.java`
- Create: `modules/platform-api/src/main/resources/manifests/echo-rest.json` (sample ready manifest)

**Interfaces:**
- Consumes: JWT auth from Task 3
- Produces:
  - `POST /api/connectors` body `{name, manifest}` → connector + version 1
  - `GET /api/connectors`
  - `GET /api/connectors/{id}`
  - Manifest JSON schema minimal: `{ "id", "name", "transport":"http|websocket", "request":{...}, "polling":{...}, "output":{"topic":"..."} }`

- [ ] **Step 1: Write ConnectorIT**

```java
@Test
void createAndListConnector() {
  String jwt = login();
  var created = postAuth(jwt, "/api/connectors", Map.of(
      "name", "echo",
      "manifest", objectMapper.readTree(sampleManifest)
  ));
  assertThat(created.get("id")).isNotNull();
  var list = getAuth(jwt, "/api/connectors");
  assertThat(list).isNotEmpty();
}
```

- [ ] **Step 2: Run — fail; implement service + controller; run — pass**

Validate transport ∈ {http, websocket, webhook}. On create: insert connector + version_number=1 status=`CREATED`.

- [ ] **Step 3: Commit**

```bash
git commit -am "feat(platform-api): connector CRUD with ready manifest"
```

---

### Task 5: Pipeline start — local stages + pending runtime stages

**Files:**
- Create: `.../pipeline/PipelineService.java`
- Create: `.../pipeline/PipelineController.java`
- Create: `.../pipeline/PipelineExecutionRepository.java`
- Create: `.../pipeline/StageStatus.java` enum `PENDING, RUNNING, SUCCESS, FAILED, SKIPPED, WAITING`
- Create: `.../pipeline/PipelineIT.java`

**Interfaces:**
- Consumes: connector + version
- Produces:
  - `POST /api/connectors/{id}/pipeline/start` → `executionId`
  - `GET /api/connectors/{id}/pipeline` → execution + stages[]
  - On start: create all stages PENDING; set `AI_GENERATE`+`VALIDATE` to SUCCESS immediately (ready manifest); set `AI_REVIEW` SKIPPED; leave BUILD/SANDBOX/TEST for runtime; do **not** yet publish Redis (Task 6)

- [ ] **Step 1: Write PipelineIT**

```java
@Test
void startPipelineCreatesStagesWithLocalSuccess() {
  var exec = startPipeline(connectorId);
  assertThat(exec.status()).isEqualTo("RUNNING");
  assertThat(stage(exec, "AI_GENERATE").status()).isEqualTo("SUCCESS");
  assertThat(stage(exec, "VALIDATE").status()).isEqualTo("SUCCESS");
  assertThat(stage(exec, "SANDBOX").status()).isEqualTo("PENDING");
}
```

- [ ] **Step 2: Implement PipelineService.createExecution; run tests PASS**

- [ ] **Step 3: Commit**

```bash
git commit -am "feat(platform-api): pipeline execution snapshot with local stages"
```

---

### Task 6: Redis Streams — publish commands from platform-api

**Files:**
- Create: `.../messaging/RedisStreamsConfig.java`
- Create: `.../messaging/CommandPublisher.java`
- Create: `.../messaging/StreamNames.java` (`platform.commands`, `platform.facts`, `platform.telemetry`)
- Modify: `PipelineService` — after local stages, XADD `sandbox.start`
- Create: `.../messaging/CommandPublisherIT.java` (Testcontainers Redis)

**Interfaces:**
- Consumes: `EventEnvelope`, `EventType.SANDBOX_START`
- Produces: `CommandPublisher.publish(EventEnvelope)` → Redis Stream `platform.commands`
- Stream field: `payload` = JSON envelope string; also `type` field for cheap filtering

```java
public interface CommandPublisher {
  void publish(EventEnvelope envelope);
}
```

- [ ] **Step 1: Write IT that starts pipeline and asserts stream length ≥ 1**

Use `StringRedisTemplate.opsForStream().read(...)` or `XRANGE`.

- [ ] **Step 2: Implement publisher with Lettuce; wire into PipelineService after VALIDATE**

Payload must include `mode: SANDBOX`, `manifest`, `connectorId`, `executionId`, `versionId`.

- [ ] **Step 3: Tests PASS; commit**

```bash
git commit -am "feat(platform-api): publish sandbox.start to Redis Streams"
```

---

### Task 7: sandbox-runtime — consume commands + Docker executor

**Files:**
- Create: `modules/sandbox-runtime/.../messaging/CommandConsumer.java`
- Create: `modules/sandbox-runtime/.../docker/DockerSandboxExecutor.java`
- Create: `modules/sandbox-runtime/.../docker/SandboxExecutor.java`
- Create: `modules/sandbox-runtime/.../instance/InstanceRepository.java`
- Create: `modules/sandbox-runtime/src/main/resources/application.yml`
- Create: `modules/sandbox-runtime/src/main/resources/db/migration/V1__instances.sql` (optional H2/Postgres local)
- Create: Dockerfile for echo connector worker image OR use `curlimages/curl` + script for MVP smoke
- Create: `.../docker/DockerSandboxExecutorIT.java` (needs Docker available; mark `@EnabledIf` or JUnit assumption)

**Interfaces:**
- Consumes: stream `platform.commands` consumer group `sandbox-runtime`
- Produces:
  ```java
  public interface SandboxExecutor {
    String start(SandboxSpec spec); // returns instanceId / containerId
    void stop(String instanceId);
  }
  public record SandboxSpec(String connectorId, String executionId, String versionId,
                            String mode, JsonNode manifest, Duration ttl) {}
  ```
- On `sandbox.start`: create container, XADD `sandbox.started`, then `sandbox.progress`, then `sandbox.finished` (or `failed`)
- MVP container: simple image that prints JSON lines to stdout as “events” for 10–30s then exits (SANDBOX) or loops (PRODUCTION)

- [ ] **Step 1: Unit-test CommandConsumer parsing with mock executor**

```java
@Test
void onSandboxStartCallsExecutorAndPublishesStarted() {
  consumer.onMessage(envelope(SANDBOX_START));
  verify(executor).start(any());
  verify(factPublisher).publish(argThat(e -> e.type() == SANDBOX_STARTED));
}
```

- [ ] **Step 2: Implement consumer + Docker Java API (`docker-java` or Testcontainers DockerClient)**

Limits: CPU/memory from config defaults (`0.5` CPU, `512m`). Network: bridge. Label containers `diploma.connectorId=...`.

- [ ] **Step 3: Manual/IT smoke with real Docker; commit**

```bash
git commit -am "feat(sandbox-runtime): consume commands and run Docker sandboxes"
```

---

### Task 8: platform-api — consume facts → update stages + SSE

**Files:**
- Create: `.../messaging/FactConsumer.java`
- Create: `.../pipeline/PipelineSseHub.java`
- Create: `.../pipeline/PipelineSseController.java`
- Modify: `PipelineService.applyFact(EventEnvelope)`
- Create: `.../pipeline/PipelineSseIT.java`

**Interfaces:**
- Consumes: stream `platform.facts` (and optionally telemetry for hub ignore)
- Produces:
  - `GET /api/executions/{id}/stream` text/event-stream events: `stage.updated`, `log.append`, `execution.finished`
  - `applyFact`: map `sandbox.started` → BUILD/SANDBOX RUNNING; `progress` → update log_ref/result; `finished` → SUCCESS + advance to TEST command or mark TEST; on failure → FAILED
  - After SANDBOX+TEST success path: run ANALYZE stub, QUALITY_GATES (pass if no error), set status `WAITING_APPROVAL`, stage APPROVAL=`WAITING`

```java
public interface PipelineSseHub {
  void emit(UUID executionId, String eventName, Object data);
  Flux<ServerSentEvent<String>> subscribe(UUID executionId); // or SseEmitter registry
}
```

- [ ] **Step 1: Write test with embedded Redis + mock fact that stage becomes SUCCESS**

- [ ] **Step 2: Implement FactConsumer + SseEmitter registry (Spring MVC `SseEmitter` is fine)**

- [ ] **Step 3: PASS; commit**

```bash
git commit -am "feat(platform-api): apply runtime facts and stream pipeline SSE"
```

---

### Task 9: analytics — ingest + ClickHouse + metrics API

**Files:**
- Create: `modules/analytics/.../ingest/TelemetryConsumer.java`
- Create: `modules/analytics/.../ch/ClickHouseMigrator.java` or init SQL on startup
- Create: `modules/analytics/.../ch/schema.sql`
- Create: `modules/analytics/.../api/MetricsController.java`
- Create: `modules/analytics/.../AnalyticsIT.java`

**Interfaces:**
- Consumes: `platform.facts` + `platform.telemetry` (or single `platform.events` if you unify — prefer reading both streams)
- Produces:
  - ClickHouse table `telemetry_events (event_id, type, connector_id, execution_id, stage, ts, payload String)`
  - `GET /api/metrics?executionId=&stage=` → list/aggregate (platform-api may proxy later; SPA can call analytics directly in MVP with open metrics or JWT shared secret)

MVP auth for analytics: same JWT secret validation OR internal-only network. Prefer validate JWT with shared secret for simplicity.

- [ ] **Step 1: IT with Testcontainers ClickHouse + Redis — publish envelope, query metrics**

- [ ] **Step 2: Implement consumer insert; MetricsController; PASS; commit**

```bash
git commit -am "feat(analytics): ingest stream events into ClickHouse"
```

---

### Task 10: Approve → Deploy PRODUCTION → Rollback

**Files:**
- Modify: `PipelineController` / `ConnectorController`
- Create: `.../deploy/DeployService.java`
- Create: `.../deploy/DeployIT.java`

**Interfaces:**
- Consumes: execution in `WAITING_APPROVAL`
- Produces:
  - `POST /api/connectors/{id}/approve` `{executionId}` → publish `deploy` mode=PRODUCTION
  - `POST /api/connectors/{id}/rollback` `{versionId}` → publish `rollback`
  - `POST /api/connectors/{id}/stop`
  - On `deploy.finished` fact → stages DEPLOY/RUNNING SUCCESS + `deployments` row
  - On rollback fact → update deployment pointers

- [ ] **Step 1: Write DeployIT** (can mock runtime by publishing facts manually after command asserted)

```java
@Test
void approvePublishesDeployAndMarksRunningWhenFactArrives() {
  approve(executionId);
  assertCommandPublished(EventType.DEPLOY);
  publishFact(DEPLOY_FINISHED);
  assertThat(pipeline(connectorId).status()).isEqualTo("SUCCESS");
  assertThat(stage("RUNNING").status()).isEqualTo("SUCCESS");
}
```

- [ ] **Step 2: Implement; extend sandbox-runtime for DEPLOY/ROLLBACK/STOP; PASS; commit**

```bash
git commit -am "feat: approve, deploy PRODUCTION, and rollback flow"
```

---

### Task 11: Frontend — auth, connectors, pipeline live view

**Files:**
- Create: `frontend/package.json`, Vite React-TS scaffold
- Create: `frontend/src/api/client.ts` (fetch + JWT)
- Create: `frontend/src/pages/LoginPage.tsx`
- Create: `frontend/src/pages/ConnectorsPage.tsx`
- Create: `frontend/src/pages/ConnectorDetailPage.tsx`
- Create: `frontend/src/components/PipelineStrip.tsx`
- Create: `frontend/src/hooks/usePipelineSse.ts`

**Interfaces:**
- Consumes: platform-api REST + SSE; analytics metrics GET
- Produces: UI matching phase1 mental model — list connectors, detail with pipeline stages, Approve/Deploy/Rollback buttons

- [ ] **Step 1: Scaffold Vite app; `npm create vite@latest frontend -- --template react-ts`**

- [ ] **Step 2: Implement login + token in `localStorage`**

- [ ] **Step 3: Connectors list/create (paste ready manifest JSON)**

- [ ] **Step 4: PipelineStrip — GET snapshot then `EventSource` with `Authorization` workaround: prefer query `?access_token=` for SSE or fetch-stream polyfill — document chosen approach in README (`EventSource` cannot set headers; use `?token=` for MVP)

- [ ] **Step 5: Manual check against running stack; commit**

```bash
git add frontend
git commit -m "feat(frontend): login, connectors, live pipeline strip"
```

---

### Task 12: Compose app services + end-to-end smoke script

**Files:**
- Modify: `docker-compose.yml` — build/run three Java apps + optional frontend nginx
- Create: `scripts/e2e-smoke.sh` or `scripts/e2e-smoke.ps1`
- Create: `modules/platform-api/Dockerfile` (+ runtime, analytics)
- Modify: `README.md` — full happy-path instructions

**Interfaces:**
- Consumes: all previous tasks
- Produces: one-command local demo path

- [ ] **Step 1: Dockerfiles using `eclipse-temurin:21-jre` + layered jar**

- [ ] **Step 2: Smoke script**

```powershell
# login → create connector → start pipeline → poll until WAITING_APPROVAL → approve → check RUNNING
```

- [ ] **Step 3: Run smoke against Compose; fix gaps; commit**

```bash
git commit -am "chore: Compose app services and e2e smoke path"
```

---

## Spec coverage checklist

| Spec item | Task |
|-----------|------|
| 3 services + SPA | 1, 11, 12 |
| Postgres pipeline SoT | 3, 5, 8 |
| Redis Streams commands/facts | 2, 6, 7, 8 |
| Docker SANDBOX/PRODUCTION | 7, 10 |
| ClickHouse analytics | 9 |
| JWT + Flyway + Testcontainers | 3 (+ ITs throughout) |
| Ready manifest (no AI) | 4, 5 |
| Approve / deploy / rollback | 10 |
| Pipeline SSE UI | 8, 11 |
| Out of scope AI/Kafka/etc. | respected |

---

## Self-review notes

- No Kafka, no AI Builder tasks included.
- Event type wire names centralized in `common-events` (Task 2) — later tasks must use enum, not raw strings.
- SSE auth uses query token in MVP (Task 11) — documented limitation.
- `ANALYZE` / `QUALITY_GATES` stay stubs inside `platform-api` (Tasks 5/8/10), not separate services.
