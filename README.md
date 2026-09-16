# Diploma Platform — MVP Phase 1

Maven multi-module monorepo (`modules/`) + Docker Compose infra.

| Service | Module | Port (default) |
|---------|--------|----------------|
| Control plane | `platform-api` | 8080 |
| Data plane | `sandbox-runtime` | 8081 |
| Telemetry | `analytics` | 8082 |

## Prerequisites

- Java 21
- Maven 3.9+ (must be on `PATH`; no wrapper in repo yet)
- Docker (for infra and later sandbox isolation)

## Infra

```bash
docker compose up -d
```

Postgres `:5432`, Redis `:6379`, ClickHouse `:8123` / `:9000`.

## Build

From repo root:

```bash
mvn -q -DskipTests package
```

## Run services

Three terminals:

```bash
mvn -pl modules/platform-api spring-boot:run
mvn -pl modules/sandbox-runtime spring-boot:run
mvn -pl modules/analytics spring-boot:run
```
