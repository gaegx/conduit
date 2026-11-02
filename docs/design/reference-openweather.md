# Reference API: OpenWeather Current Weather 2.5

**Status:** design baseline  
**Docs:** https://openweathermap.org/current  
**Base URL:** `https://api.openweathermap.org`  
**Primary operation:** `GET /data/2.5/weather`

Used as the first real-world target for YAML Connector Manifest and API Study prompts.

---

## Why this API

| Criterion | Fit |
|-----------|-----|
| Auth | Simple API key (`appid` query) |
| Transport | HTTP GET — maps to polling connector |
| Docs | Public HTML docs (no official OpenAPI) → forces both OAS fixture + LLM HTML path |
| Free tier | Current Weather on free plan (rate limits apply) |
| Response | Stable JSON with nested fields for `map` |

---

## Doc facts → Manifest fields

| Doc fact | Value / notes | Manifest field |
|----------|---------------|----------------|
| Base URL | `https://api.openweathermap.org` | `spec.source.url` (full) or base + path |
| Path | `/data/2.5/weather` | included in `url` |
| Method | `GET` | `spec.source.method` |
| Auth type | API key | `spec.auth.type: apiKey` |
| Auth placement | query param `appid` | `spec.auth.in: query`, `spec.auth.name: appid` |
| Secret | User API key | `secretRef: OPENWEATHER_API_KEY` — never commit plaintext |
| Location by city | `q={city name}` | `spec.source.query.q: "{{params.city}}"` |
| Location by coords | `lat`, `lon` | alternative query params |
| Units | `standard` \| `metric` \| `imperial` | `spec.source.query.units` |
| Language | `lang` optional | optional query |
| Mode | `xml` / `html` optional — we use JSON default | omit `mode` |
| Polling cadence | not specified; product chooses | `spec.polling.interval` (e.g. `60s`) |
| Free rate limit | ~60 calls/min (product-dependent) | `spec.resources.rateLimit` hint |
| HTTP 401 | Invalid / missing key | error class `auth` |
| HTTP 404 | City not found | error class `upstream_4xx` |
| HTTP 429 | Rate limited | error class `rate_limit` |

---

## Example request

```http
GET /data/2.5/weather?q=Moscow&units=metric&appid=YOUR_KEY HTTP/1.1
Host: api.openweathermap.org
```

---

## Response fields (subset used for mapping)

| JSON path | Meaning | Suggested event field |
|-----------|---------|------------------------|
| `$.name` | City name | `city` |
| `$.dt` | Observation unix time | `observedAt` (convert to ISO in connector/SDK) |
| `$.main.temp` | Temperature | `temp` |
| `$.main.humidity` | Humidity % | `humidity` |
| `$.main.pressure` | Pressure hPa | `pressure` |
| `$.weather[0].main` | Condition group | `condition` |
| `$.weather[0].description` | Human text | `description` |
| `$.wind.speed` | Wind speed | `windSpeed` |
| `$.coord.lat` / `$.coord.lon` | Coordinates | `lat` / `lon` |

Full raw body is always emitted; `map` is optional projection for canonical event payload.

---

## OpenAPI → ApiModel mapping (general)

Used by deterministic parser (fixture: [`fixtures/openapi/openweather-current.yaml`](../../fixtures/openapi/openweather-current.yaml)).

| OpenAPI location | ApiModel field |
|------------------|----------------|
| `info.title` / `info.description` | `api.title` / `api.description` |
| `servers[0].url` | `api.baseUrl` |
| `paths.{path}.{method}` | `operations[]` entry |
| `operationId` | `operations[].id` |
| `summary` / `description` | `operations[].summary` / `description` |
| `parameters[]` where `in=query\|path\|header` | `operations[].parameters[]` |
| `parameters[].required` | `parameters[].required` |
| `parameters[].schema` | `parameters[].schema` |
| `components.securitySchemes.*` | `authSchemes[]` |
| `security` / operation `security` | `operations[].auth` refs |
| `responses.200.content.application/json.schema` | `operations[].responseSchema` |
| Heuristic: `GET` + no body | `operations[].connectorCandidate: polling` |

### Polling candidacy rules

An operation is a **source candidate** when:

1. Method is `GET` (or documented streaming/WS — out of scope for v1).
2. Response is JSON object/array with observable data.
3. Not a pure write/`DELETE` admin endpoint.
4. Params can be satisfied by static config + secrets + user params.

---

## HTML / NL → ApiModel rules

When only HTML docs or natural language are available:

1. LLM must output **ApiModel JSON only** (schema: [`schemas/api-model.schema.json`](../../schemas/api-model.schema.json)).
2. Must not invent base URLs not present in the source text.
3. Auth must be explicit (`none` \| `apiKey` \| `bearer` \| `basic` \| `unknown`).
4. Rate limits / error codes copied when stated; else `null` + warning.
5. Confidence score `0..1` per operation.

---

## Design invariant

```text
Docs / OpenAPI / NL  →  ApiModel  →  Manifest YAML  →  SDK runner
```

Never skip ApiModel validation when generating a manifest.
