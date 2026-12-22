# Conduit

Conduit turns an API description into a running connector. An operator supplies OpenAPI, a documentation URL, documentation text, or a Manifest YAML. The platform researches the source, builds a Manifest, checks it in a sandbox, and after approval starts collection.

The platform stores the executable version. GitHub is export and import only: a connector is never deployed from live git HEAD.

## What it does

- Creates a connector from an OpenAPI URL, an OpenAPI file, a documentation URL, documentation text, or Manifest YAML.
- Researches the source and writes a Connector Manifest.
- Pauses research when a required value is missing, then continues after an answer in the connector chat.
- Validates the Manifest, runs it in an isolated sandbox container, and applies quality gates.
- Waits for approval, then starts a separate container for the working connector.
- Stores collected records and exports them as CSV.
- Keeps connector secrets encrypted. The interface shows secret names and does not return secret values.
- Shows pipeline stages live and links runtime metrics to Grafana.

The control plane is available in English and Russian.

## Architecture

| Service | Role | Port |
| --- | --- | --- |
| Frontend | Control plane UI | 5173 |
| `platform-api` | Auth, connectors, pipeline, secrets, SSE | 8080 |
| `research` | Documentation to Manifest | 8084 |
| `sandbox-runtime` | Starts one container per connector run | 8081 |
| `analytics` | Telemetry and collected records | 8082 |
| Postgres | Platform state | 5432 |
| Redis | Commands, facts, and telemetry streams | 6379 |
| ClickHouse | Telemetry and records | 8123 |
| Object storage | Manifest packages addressed by digest | 9002 |
| Grafana | Dashboards | 3001 |

Pipeline:

```text
RESEARCH → AI_GENERATE → VALIDATE → AI_REVIEW → BUILD → SANDBOX → TEST
  → ANALYZE → QUALITY_GATES → APPROVAL → DEPLOY → RUNNING
```

Research uses a language model when the source is documentation text or a documentation page. OpenAPI is parsed directly. `AI_GENERATE` fixes the researched Manifest as a platform artifact. The runner executes that Manifest.

Each sandbox check and each working deployment starts its own Docker container from `diploma/connector-runner:local`.

## Requirements

- Java 21
- Maven 3.9+
- Docker with Linux containers
- Node.js 22 for frontend development and tests

Documentation research needs a model key:

```powershell
$env:APP_LLM_ENABLED = "true"
$env:APP_LLM_API_KEY = "your-key"
```

## Run locally

From the repository root:

```powershell
docker compose up --build -d
```

Then open:

- UI: http://localhost:5173
- API: http://localhost:8080
- Grafana: http://localhost:3001

Local Compose signs in as `admin` / `admin`. Change these values before any shared deployment.

```powershell
docker compose ps
docker compose logs -f platform-api research sandbox-runtime analytics
docker compose down
```

`docker compose down -v` also removes local database volumes.

## Create a connector

1. Sign in and open **Create connector**.
2. Choose a source:
   - OpenAPI URL or file, plus the collection goal.
   - Documentation URL, plus the collection goal.
   - Documentation text. The pasted text is the collection goal.
   - Your own Manifest YAML.
3. Start the pipeline and follow the stages.
4. Answer the chat if research needs a parameter, interval, or secret name.
5. Approve the connector after the sandbox checks pass.
6. Open **Data** to inspect records and download CSV.

A public documentation page must contain the API text. A page that only loads a script shell is a poor research source.

## Trust and secrets

On create or research success, the platform stores the Manifest, computes a SHA-256 digest, and writes the package to object storage. Sandbox and deploy load that package and refuse to start if the digest does not match.

```http
POST /api/connectors/{id}/export/github
POST /api/connectors/{id}/import/github
```

Import creates a new platform version and runs the pipeline again.

Secret values are written once, stored encrypted, and injected into the connector container for that run.

## Observability

Grafana opens **Platform overview** by default. Other dashboards:

- Connector performance
- LLM token consumption
- Platform logs

Local Grafana login is `admin` / `admin`.

## Tests

```powershell
mvn -q test
mvn -q -f services/research/pom.xml test
cd frontend
npm ci
npm test
npm run build
```

Research sits outside the root Maven reactor. Install `modules/common-events` first if the research build cannot resolve it:

```powershell
mvn -q -pl modules/common-events install -DskipTests
```

The Compose smoke path is:

```powershell
.\scripts\e2e-smoke.ps1
```

## Documentation

- [Product](PRODUCT.md)
- [Design system](DESIGN.md)
- [Manifest v1](docs/design/connector-manifest-v1.md)
- [Artifact trust](docs/design/connector-artifact-trust.md)
- [Research](docs/design/research-agent.md)
- [Stand checklist](docs/runbooks/research-frontend-e2e-stand.md)
- [Observability](observability/README.md)
