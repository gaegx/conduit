# Platform overview dashboard

**Date:** 2026-12-21  
**Status:** approved  
**Scope:** Grafana home dashboard for the whole Conduit stand, not one connector

## Goal

Open Grafana and see whether the platform is healthy: how many connectors are live, what is waiting or failed, and how the whole fleet is collecting data.

## Decisions

- The new dashboard `Platform overview` is the Grafana home screen. The connector, LLM, and logs dashboards stay available.
- Current state comes from Postgres: connector count, executions in `SUCCESS` + `RUNNING`, `WAITING_APPROVAL`, and `FAILED`.
- Traffic for the selected time range comes from ClickHouse `telemetry_events`: request count, error count, error share, p95 latency, and collected `telemetry.event` records.
- Charts show fleet requests and errors, fleet p95 latency, and collected records over time. No connector filter.
- Tables list live executions, approval waits with age, recent failed executions with stage and error summary, and last request time per connector.
- Redis load is on the same overview: availability, commands per second, memory, connected clients, stream lag, and pending messages for `platform.commands`, `platform.facts`, and `platform.telemetry`.
- Redis metrics are scraped by Prometheus from `redis_exporter`. The exporter and Prometheus stay on the Compose network and are not published on the host.
- The same overview shows Postgres, ClickHouse, and MinIO load: availability, throughput, memory or connections, disk or object usage, and errors.
- Postgres is scraped through `postgres_exporter`. ClickHouse exposes its own Prometheus endpoint on the Compose network. MinIO cluster metrics are scraped from `/minio/v2/metrics/cluster`.
- CPU, JVM, and host metrics stay out of this dashboard. The VPS also runs other applications.
- After this dashboard, the next ones are a pipeline funnel and a fleet view of every connector.

## Out of scope

- Changing connector runtime metrics.
- Host CPU, disk, and JVM dashboards.
