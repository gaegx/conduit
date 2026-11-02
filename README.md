# Diploma Platform - MVP Phase 1

Maven multi-module monorepo (`modules/`) with Docker Compose for the local demo stack.

| Service | Module | Port |
| --- | --- | --- |
| Control plane | `platform-api` | 8080 |
| Data plane | `sandbox-runtime` | 8081 |
| Telemetry | `analytics` | 8082 |
| Research (independent) | `services/research` | 8084 |
| Frontend | `frontend` (Compose nginx) | 5173 |
| Postgres | Compose infra | 5432 |
| Redis | Compose infra | 6379 |
| ClickHouse HTTP/native | Compose infra | 8123 / 9000 |
| Object storage (S3 API via Silo; service `minio`) | Compose infra | 9002 (API) / 9001 (console) |

## Prerequisites

- Java 21
- Maven 3.9+ (`mvn` on `PATH`, or invoke your Maven executable directly)
- Docker Desktop with Linux containers enabled
- Node.js 20+ for the optional frontend dev server

On Windows, this task was developed with:

```powershell
$env:JAVA_HOME = "C:\Program Files\Microsoft\jdk-21.0.11.10-hotspot"
$mvn = "$env:TEMP\apache-maven-3.9.6\bin\mvn.cmd"
```

## Run the Full Local Stack

From the repository root:

```powershell
docker compose up --build -d
```

Compose builds and starts:

- `platform-api` with Postgres, Redis, and MinIO artifact store
- `sandbox-runtime` with Redis, MinIO (digest verify), and Docker socket access
- `analytics` with ClickHouse and Redis
- `research` on `:8084` (independent service; Redis `research.start` / `research.finished`)
- `minio` service (image `pgsty/silo`) for connector artifact blobs (`contentDigest` / `artifactUri`). Upstream `minio/minio` was removed from Docker Hub.
- `frontend` on `:5173` (nginx SPA; proxies `/api` → platform-api, `/api/metrics` → analytics)

The sandbox runtime uses the Docker socket to spawn connector containers. On Docker Desktop for Windows, `docker-compose.yml` mounts it as:

```yaml
//var/run/docker.sock:/var/run/docker.sock
```

Check service status:

```powershell
docker compose ps
docker compose logs -f platform-api sandbox-runtime analytics
```

Stop the stack:

```powershell
docker compose down
```

Remove local data volumes when you want a clean database:

```powershell
docker compose down -v
```

## Connector runner image

Sandbox/production containers use `diploma/connector-runner:local` (Manifest v1 HTTP polling via SDK).

Build just the runner:

```powershell
docker compose build connector-runner
```

Optional secrets for connectors (forwarded into containers when prefixed with `SECRET_`):

```yaml
# docker-compose.yml → sandbox-runtime.environment
SECRET_OPENWEATHER_API_KEY: your-key
```

After `docker compose up --build -d`, run:

```powershell
.\scripts\e2e-smoke.ps1
```

The smoke script performs the happy path:

1. Login as `admin` / `admin`.
2. Create a connector from `modules/platform-api/src/main/resources/manifests/echo-rest.yaml`.
3. Start a pipeline.
4. Poll until `WAITING_APPROVAL`.
5. Approve the execution.
6. Confirm the execution reaches `RUNNING` or `SUCCESS`.

Useful overrides:

```powershell
.\scripts\e2e-smoke.ps1 -ApiBaseUrl http://localhost:8080 -TimeoutSeconds 180
.\scripts\e2e-smoke.ps1 -ManifestPath .\path\to\manifest.json
```

If the script times out, it prints the status and stage history it observed before failing.

## Build Without Docker

```powershell
mvn -q -DskipTests package
```

Or with an explicit Maven path:

```powershell
& $mvn -q -DskipTests package
```

## Run Services Without Docker

Start only the infra:

```powershell
docker compose up -d postgres redis clickhouse
```

Then run Java terminals:

```powershell
mvn -pl modules/platform-api spring-boot:run
mvn -pl modules/sandbox-runtime spring-boot:run
mvn -pl modules/analytics spring-boot:run
# Research is outside the reactor:
#   mvn -f services/research/pom.xml spring-boot:run
```

When running the Java apps on the host, their default config points at localhost infra ports.

## Research Service

Independent app: [`services/research`](services/research) (port `8084`). Not a module of `diploma-platform`.

```powershell
mvn -f pom.xml -pl modules/common-events -am install -DskipTests
mvn -f services/research/pom.xml spring-boot:run
```

- Product: Redis `research.start` → `research.finished` (consumer group `research`)
- Sync eval: `POST /api/study` (JWT = same `APP_JWT_SECRET` as platform-api)
- Design: [docs/design/research-agent.md](docs/design/research-agent.md), [research-service-internals.md](docs/design/research-service-internals.md)

Docs-only path needs OpenRouter: `APP_LLM_ENABLED=true`, `APP_LLM_API_KEY=sk-or-...`

## Connector artifacts (platform SoT)

Create connector stores a canonical manifest blob + `contentDigest` (SHA-256). Compose uses MinIO (`s3://connectors/...`). Local runs default to `app.artifacts.type=local`.

GitHub is **export/import only** — never the runtime source of truth:

```http
POST /api/connectors/{id}/export/github
{ "owner": "acme", "repo": "connectors", "branch": "main", "pathPrefix": "connectors" }

POST /api/connectors/{id}/import/github
{ "owner": "acme", "repo": "connectors", "path": "connectors/echo-rest/manifest.yaml", "ref": "main" }
```

Import creates a **new** version (re-validate + pipeline). Sandbox/deploy load the blob by `artifactUri` and verify digest.

See `docs/design/connector-artifact-trust.md`.

## Observability (Grafana + Loki)

Compose also starts:

| Service | Port | Purpose |
|---------|------|---------|
| Grafana | 3001 (container 3000) | Dashboards (perf, LLM tokens, logs) |
| Loki | 3100 | Log store |
| Alloy | — | Docker log shipper → Loki |

Login: **admin / admin**. Provisioned dashboards:

- **Connector performance** — latency avg/p95, request/error rate, pipeline stage durations
- **LLM token consumption** — prompt/completion/total by model & Research role
- **Platform logs** — Loki explore by compose service

Telemetry path: connector-runner / Research → Redis `platform.telemetry` → analytics → ClickHouse. LLM token metrics require `APP_LLM_ENABLED=true` + OpenRouter key on `research`.

## Stand verification (Research UI)

Checklist for Research → Manifest E2E on a stand (UI, NEEDS_INPUT, manifest, optional Grafana):

[`docs/runbooks/research-frontend-e2e-stand.md`](docs/runbooks/research-frontend-e2e-stand.md)

Product overview slides: [`docs/Diploma-Platform.pptx`](docs/Diploma-Platform.pptx)  
Mentor deck: [`docs/Diploma-Platform-mentor.pptx`](docs/Diploma-Platform-mentor.pptx)

## Frontend

Compose serves the UI at **http://localhost:5173** (nginx + reverse proxy to APIs).

For hot-reload local development instead of the image:

```powershell
cd frontend
npm install
npm run dev
```

Optional Grafana link override (Compose build-arg / Vite env):

```powershell
$env:VITE_GRAFANA_URL = "http://localhost:3001"
```
