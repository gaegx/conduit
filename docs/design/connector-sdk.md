# Connector SDK

**Status:** design + SPI skeleton  
**Module:** [`modules/connector-sdk`](../../modules/connector-sdk)  
**Consumers:** connector runner image, declarative `ManifestHttpConnector`, later AI-generated classes

---

## Boundaries

| Layer | Owns | Does not own |
|-------|------|--------------|
| **Connector SDK** | SPI, lifecycle helpers, config access, event/metric emit APIs, error classes | Docker, Redis Streams, pipeline stages, JWT |
| **Connector impl** | Source-specific fetch/parse/map OR thin declarative binding to Manifest | Bus transport details |
| **sandbox-runtime** | Container lifecycle, resource limits, mode SANDBOX/PRODUCTION, fact publishing | Business meaning of weather fields |

Same SDK binary is used in SANDBOX and PRODUCTION; runtime injects different limits and TTL via `ConnectorContext`.

---

## SPI

```java
public interface DataConnector {
    void start(ConnectorContext context) throws Exception;
    void stop();
    ConnectorStatus status();
}
```

### ConnectorContext

Provides:

- `connectorId`, `executionId`, `versionId`
- `mode`: `SANDBOX` | `PRODUCTION`
- `config()`: resolved manifest tree / typed view
- `params()`: user parameters (`city`, …)
- `secrets()`: `SecretsProvider.get(ref)` — never log values
- `events()`: `EventEmitter`
- `metrics()`: `MetricEmitter`
- `clock()` / scheduler hooks (optional)

### ConnectorStatus

Enum (or record): `NEW`, `STARTING`, `RUNNING`, `STOPPING`, `STOPPED`, `FAILED`.

### EventEmitter

```java
void emit(ConnectorEvent event);
```

`ConnectorEvent` minimal fields:

| Field | Notes |
|-------|-------|
| `eventType` | from `spec.map.eventType` or default `RAW` |
| `occurredAt` | Instant |
| `payload` | projected map and/or raw JSON |
| `raw` | optional original body |
| `metadata` | connectorId, topic, source url hash |

Runtime maps emits → `TELEMETRY_EVENT` / bus envelope in [`common-events`](../../modules/common-events).

### MetricEmitter

Counters/timers: `requests_total`, `errors_total`, `latency_ms`, custom tags. Runtime forwards as `TELEMETRY_METRIC`.

---

## Error taxonomy

Connectors / SDK should classify failures:

| Class | Examples | Suggested behavior |
|-------|----------|--------------------|
| `auth` | 401/403 | fail fast; do not tight-loop |
| `rate_limit` | 429 | backoff (SDK helper later) |
| `upstream_4xx` | 404 bad city | count error; continue if transient config |
| `upstream_5xx` | 500/502 | retry with backoff |
| `network` | timeout/DNS | retry |
| `config` | missing secret | fail start |

MVP SDK may only define the enum + exception type; retry helpers can land next.

---

## Declarative runner

`ManifestHttpConnector` (implementation plan):

1. Read Manifest v1 from context config.
2. On schedule (`polling.interval`), build HTTP request from `source` + placeholders.
3. Execute request; classify status codes.
4. Optionally apply `map.fields` JSONPath projection.
5. `events().emit(...)` to `output.topic`.
6. Update status / metrics.

AI-generated connectors implement the same `DataConnector` when logic exceeds declarative HTTP.

---

## Lifecycle

```text
construct → start(ctx) → RUNNING → (poll loop) → stop() → STOPPED
                         ↘ FAILED
```

- `start` must be idempotent-safe (runtime should not double-start one instance).
- `stop` must be graceful: cancel polls, flush emitters if buffered.
- Heartbeat: runtime may scrape `status()`; connector should not block `status()`.

---

## Packaging

```text
connector-runner.jar
  depends on connector-sdk
  main: ConnectorMain
  env: CONNECTOR_ID, EXECUTION_ID, VERSION_ID, MODE, MANIFEST_PATH, SECRET_*
```

`DockerSandboxExecutor` currently runs busybox echo stubs — replace image with runner that loads Manifest YAML and starts `ManifestHttpConnector` (follow-up ticket).

---

## Mapping to common-events

| SDK emit | EventType | stage |
|----------|-----------|-------|
| metric | `TELEMETRY_METRIC` | SANDBOX / RUNNING |
| event | `TELEMETRY_EVENT` | SANDBOX / RUNNING |
| fatal start failure | `SANDBOX_FAILED` (runtime) | SANDBOX |

SDK never publishes Redis directly; emitters are callbacks implemented by runner/runtime.

---

## Non-goals (SDK v1)

- Kafka client
- Full adaptive resource manager
- OpenAPI parser (belongs to API Study)
- LLM calls
