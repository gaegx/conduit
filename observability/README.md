# Observability stack

Local product observability for Diploma Platform.

## Components

- **Grafana** host `:3001` → container `:3000` — dashboards (admin/admin)
- **Loki** `:3100` — log aggregation
- **Grafana Alloy** — ships Docker container logs to Loki
- **ClickHouse** (existing analytics) — `telemetry_events` / `telemetry_metrics`
- **Postgres** — pipeline stage timings

## Dashboards

| UID | Title | Data |
|-----|-------|------|
| `diploma-connector-perf` | Connector performance | latency, requests/errors, stage duration |
| `diploma-llm-tokens` | LLM token consumption | prompt/completion/total by model & role |
| `diploma-logs` | Platform logs | Loki by compose `service` |

## LLM token telemetry

Emitted by `services/research` on each OpenRouter call (`llm.tokens`, `llm.latency_ms`) when `APP_LLM_ENABLED=true`.

OpenAPI-only Research (LLM off) will not produce token series; connector runtime metrics still appear after sandbox.
