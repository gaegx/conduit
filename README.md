# Real-Time AI Platform — MVP scaffold

Три сервиса + `common` по design `docs/superpowers/specs/2026-09-14-mvp-phase1-architecture-design.md`.

| Сервис | Порт | Роль |
|--------|------|------|
| `platform-api` | 8080 | Control plane, Postgres, pipeline SoT, SSE |
| `sandbox-runtime` | 8081 | SANDBOX / PRODUCTION stub, facts |
| `analytics` | 8082 | ingest telemetry/facts (in-memory → ClickHouse later) |

Шина: Redis Streams (`platform.commands`, `platform.facts`, `platform.telemetry`).

## Инфра

```bash
docker compose up -d
```

Поднимает Postgres `:5432`, Redis `:6379`, ClickHouse `:8123`.

## Сборка и запуск

Сначала поставить `common` в local repo, потом сервисы:

```bash
cd services/platform-api
./mvnw -f ../common/pom.xml install -DskipTests
./mvnw -f ../platform-api/pom.xml package -DskipTests
./mvnw -f ../sandbox-runtime/pom.xml package -DskipTests
./mvnw -f ../analytics/pom.xml package -DskipTests
```

Три терминала:

```bash
cd services/platform-api && ./mvnw spring-boot:run
cd services/sandbox-runtime && ./mvnw spring-boot:run
cd services/analytics && ./mvnw spring-boot:run
```

На Windows: `mvnw.cmd`.

## Smoke

```bash
# 1. создать connector
curl -s -X POST http://localhost:8080/api/connectors -H "Content-Type: application/json" -d "{\"name\":\"demo\"}"

# 2. старт pipeline (подставь id)
curl -s -X POST http://localhost:8080/api/connectors/{id}/pipeline/start

# 3. snapshot
curl -s http://localhost:8080/api/connectors/{id}/pipeline

# 4. events в analytics
curl -s http://localhost:8082/api/events
```

Ожидание: runtime получает `sandbox.start`, шлёт facts; `platform-api` двигает stages до `WAITING_APPROVAL`; analytics видит events.

## Что stub

- AI_GENERATE = ready-manifest
- Sandbox = in-process stub (не Docker)
- Analytics = буфер в памяти (не ClickHouse writer)
- Approve / Deploy / Rollback — следующие срезы
