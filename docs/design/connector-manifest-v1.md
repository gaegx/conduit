# Connector Manifest v1 (YAML)

**Status:** design baseline  
**apiVersion:** `connector.diploma/v1`  
**Authoring format:** YAML (canonical)  
**Storage:** parsed tree in Postgres JSONB (`manifest_json`); accept YAML on create/update.

Related: [reference-openweather.md](reference-openweather.md), [connector-sdk.md](connector-sdk.md)

---

## Goals

1. Declarative enough to run **without** generated Java (HTTP polling via SDK runner).
2. Stable target for API Study → Manifest composer prompts.
3. Extensible to WebSocket later (`transport: websocket`) without breaking v1 HTTP.

---

## Top-level shape

```yaml
apiVersion: connector.diploma/v1
kind: Connector
metadata:
  id: string          # slug, immutable per connector family
  name: string        # display name
  version: "1"        # manifest schema revision hint (not platform version id)
  labels: {}          # optional
spec:
  transport: http     # http | websocket (websocket reserved)
  source: {}
  auth: {}
  polling: {}         # required for http polling sources
  output: {}
  map: {}             # optional JSONPath projection
  resources: {}       # optional limits / rate hints
  quality: {}         # optional gate hints
```

---

## Field reference

### metadata

| Field | Required | Notes |
|-------|----------|-------|
| `id` | yes | `[a-z0-9-]+` |
| `name` | yes | human title |
| `version` | yes | string, start `"1"` |
| `labels` | no | string map |

### spec.transport

| Value | Support in MVP |
|-------|----------------|
| `http` | yes — polling runner |
| `websocket` | yes — subscribe/heartbeat runner |
| `webhook` | yes — inbound receiver; sandbox posts a local probe |

### spec.source (http)

| Field | Required | Notes |
|-------|----------|-------|
| `method` | yes | `GET` for polling candidates |
| `url` | yes | absolute URL |
| `headers` | no | map; values may use `{{secrets.*}}` / `{{params.*}}` |
| `query` | no | map; same placeholders |
| `body` | no | object/string for non-GET |

Placeholders:

- `{{params.<name>}}` — user/runtime parameters
- `{{secrets.<REF>}}` — resolved from secret store; must match `auth.secretRef` when used for auth

### spec.source (websocket)

When `spec.transport: websocket`:

| Field | Required | Notes |
|-------|----------|-------|
| `url` | yes | absolute `wss://` (dev may allow `ws://` under sandbox allowlist) |
| `protocol` | no | optional subprotocol string |
| `headers` | no | map; `{{secrets.*}}` / `{{params.*}}` allowed |
| `subscribe` | yes | object describing subscribe/hello message |
| `subscribe.type` | no | logical message name |
| `subscribe.payload` | no | object/string template with placeholders |
| `heartbeat` | no | optional `{ "interval": "30s", "message": "ping" }` |

`polling` **must be omitted** (or ignored) for websocket.

Example (illustrative):

```yaml
spec:
  transport: websocket
  source:
    url: "wss://api.example.com/v1/quotes"
    headers:
      Authorization: "Bearer {{secrets.API_TOKEN}}"
    subscribe:
      type: subscribe
      payload:
        channel: "{{params.channel}}"
    heartbeat:
      interval: 30s
      message: ping
  auth:
    type: bearer
    secretRef: API_TOKEN
  output:
    topic: quotes.raw
  map:
    eventType: quote
    fields:
      price: "$.price"
```

### spec.auth

| Field | Required | Notes |
|-------|----------|-------|
| `type` | yes | `none` \| `apiKey` \| `bearer` \| `basic` |
| `in` | if apiKey | `query` \| `header` \| `cookie` |
| `name` | if apiKey | header/query name |
| `secretRef` | if not none | env/secret key name, e.g. `OPENWEATHER_API_KEY` |

**Forbidden:** plaintext API keys in committed samples.

### spec.polling

| Field | Required | Notes |
|-------|----------|-------|
| `interval` | yes for http polling | duration string: `60s`, `5m` |
| `jitter` | no | optional duration |
| `timeout` | no | per-request timeout, default platform |

### spec.output

| Field | Required | Notes |
|-------|----------|-------|
| `topic` | yes | logical stream name (Redis/Kafka topic later) |

### spec.map (optional)

| Field | Notes |
|-------|-------|
| `eventType` | canonical type string |
| `fields` | map of output field → JSONPath into raw JSON |

Raw payload is always available; `map` builds a projected `payload`.

When field paths share one array marker (`[*]` or a saved `[0]`), each HTTP poll emits one record per array item. Parent fields such as `$.metadata.count` are copied onto every record. Two different arrays in one map stay a single record.

### spec.resources (optional)

| Field | Notes |
|-------|-------|
| `rateLimit` | hint string, e.g. `60/min` |
| `memoryMb` | soft hint for runtime |
| `cpuMillis` | soft hint |

### spec.quality (optional)

| Field | Notes |
|-------|-------|
| `minSuccessRatio` | 0..1 for gates |
| `maxErrorRate` | 0..1 |

---

## Validation rules (v1)

1. `apiVersion` must be `connector.diploma/v1`.
2. `kind` must be `Connector`.
3. `metadata.id`, `metadata.name`, `metadata.version` required.
4. `spec.transport` ∈ {`http`, `websocket`}.
5. If `transport=http`: `source.method`, `source.url`, `output.topic` required; `polling.interval` required and parseable duration for polling sources.
6. If `transport=websocket`: `source.url` (`wss://` in prod), `source.subscribe`, `output.topic` required; `polling` must not be required/present.
7. If `auth.type != none`: `auth.secretRef` required.
8. Any `{{secrets.X}}` in source must have matching intended secret (warn if `auth.secretRef` differs).
9. Reject manifests that embed obvious plaintext keys (heuristic: long hex/token in `query`/`headers` without placeholder).
10. HTTP `url` must be `https://` in production mode (http allowed only in sandbox allowlist — runtime policy). WS: `wss://` in production.

---

## Samples

- [`openweather-current.yaml`](../../modules/platform-api/src/main/resources/manifests/openweather-current.yaml)
- [`echo-rest.yaml`](../../modules/platform-api/src/main/resources/manifests/echo-rest.yaml)

Legacy JSON sample [`echo-rest.json`](../../modules/platform-api/src/main/resources/manifests/echo-rest.json) remains for current UI until YAML ingest is wired.

---

## Storage / API note (follow-up impl)

Today: `CreateConnectorRequest(String name, JsonNode manifest)`.

Target:

- Accept `manifestYaml: string` **or** `manifest: object`.
- Server parses YAML → tree → validate → store JSONB.
- GET returns both `manifest` (object) and optional `manifestYaml` (serialized).
