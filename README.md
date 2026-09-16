# Diploma Platform - MVP Phase 1

Maven multi-module monorepo (`modules/`) with Docker Compose for the local demo stack.

| Service | Module | Port |
| --- | --- | --- |
| Control plane | `platform-api` | 8080 |
| Data plane | `sandbox-runtime` | 8081 |
| Telemetry | `analytics` | 8082 |
| Frontend | `frontend` | 5173 |
| Postgres | Compose infra | 5432 |
| Redis | Compose infra | 6379 |
| ClickHouse HTTP/native | Compose infra | 8123 / 9000 |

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

- `platform-api` with Postgres and Redis
- `sandbox-runtime` with Redis and Docker socket access at `/var/run/docker.sock`
- `analytics` with ClickHouse and Redis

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

## End-to-End Smoke Test

After `docker compose up --build -d`, run:

```powershell
.\scripts\e2e-smoke.ps1
```

The smoke script performs the happy path:

1. Login as `admin` / `admin`.
2. Create a connector from `modules/platform-api/src/main/resources/manifests/echo-rest.json`.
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

Then run three Java terminals:

```powershell
mvn -pl modules/platform-api spring-boot:run
mvn -pl modules/sandbox-runtime spring-boot:run
mvn -pl modules/analytics spring-boot:run
```

When running the Java apps on the host, their default config points at localhost infra ports.

## Frontend

The frontend is intentionally kept as a Vite dev server for the local MVP path:

```powershell
cd frontend
npm install
npm run dev
```
