# Stand checklist: Research → Manifest через frontend

Проверка на стенде, что путь **документация → Research → (NEEDS_INPUT) → Manifest → pipeline** работает end-to-end через UI.

Не путать с codegen: на этом пути создаётся **только Manifest**, не SDK/код коннектора.

---

## 0. Подготовка стенда

```powershell
docker compose up --build -d
docker compose ps
```

Обязательные сервисы: `platform-api`, `research`, `redis`, `postgres`, `minio`, `sandbox-runtime`, `analytics`, `connector-runner` (one-shot image build).

Опционально для observability: `grafana`, `loki`, `alloy`, `clickhouse`.

Frontend входит в Compose (`frontend` → http://\<host\>:5173). nginx проксирует `/api` на platform-api и `/api/metrics` на analytics.

Локальная разработка с hot-reload (опционально):

```powershell
cd frontend
npm install
npm run dev
```

| Что | URL / значение |
|-----|----------------|
| UI (Compose) | http://localhost:5173 |
| platform-api | http://localhost:8080 |
| research | http://localhost:8084 |
| Grafana | http://localhost:3001 |
| Login UI / Grafana | `admin` / `admin` |

Если Grafana на другом хосте/порте при сборке образа:

```powershell
$env:VITE_GRAFANA_URL = "http://<stand-host>:3001"
docker compose build frontend
```

---

## 1. Smoke: сервисы живы

- [ ] `GET http://<host>:8080/actuator/health` (или login) → OK  
- [ ] `POST /api/auth/login` `{ "username":"admin","password":"admin" }` → JWT  
- [ ] `docker compose logs research --tail 50` — нет crash-loop  
- [ ] Redis доступен обоим: platform публикует `research.start`, research читает group `research`

---

## 2. Happy path (OpenAPI, без LLM)

Сэмпл в UI уже заложен (OpenWeather OpenAPI). Intent **без** interval специально, чтобы поймать `NEEDS_INPUT`.

### 2.1 Создать коннектор из документации

1. Login → **Connectors**
2. Режим **From documentation**
3. Оставить sample OpenAPI / intent вроде: `Poll current weather for Moscow`
4. `secretRef` = `OPENWEATHER_API_KEY`, city hint = `Moscow`
5. **Create from documentation**

**Ожидание**

- [ ] Коннектор создан, `packageKind` = `RESEARCH_DRAFT` (или видно draft в detail)
- [ ] Manifest на detail — **placeholder** (`research-draft` / `example.invalid`), не финальный OpenWeather

### 2.2 Start pipeline → RESEARCH

1. Открыть коннектор → **Start pipeline**
2. Смотреть strip: `RESEARCH` → `RUNNING` / затем `WAITING`

**Ожидание**

- [ ] Статус execution = `WAITING_INPUT` (или SSE `research.needs_input`)
- [ ] Появилась форма **Research needs input**
- [ ] Среди gaps есть `POLLING_INTERVAL` (текст про интервал опроса)
- [ ] В логах research нет `FAILED` на валидном OpenAPI

Если сразу `FAILED`:

```powershell
docker compose logs research --tail 200
docker compose logs platform-api --tail 200
```

Частые причины: research не в сети Redis; JWT/secret mismatch не нужен для Redis-команд, но sync `/api/study` — да.

### 2.3 Ответить на вопросы

1. Для polling указать `60s` (или `5m`)
2. **Submit answers**

**Ожидание**

- [ ] `RESEARCH` снова `RUNNING`, затем `SUCCESS`
- [ ] `AI_GENERATE` / `VALIDATE` = `SUCCESS`, `AI_REVIEW` = `SKIPPED`
- [ ] Блок **Manifest** обновился: реальный OpenWeather-подобный YAML/JSON (URL `api.openweathermap.org`, auth apiKey, polling interval)
- [ ] `packageKind` больше не draft (`MANIFEST`), digest не `sha256:pending-research`

### 2.4 Дальше pipeline (sandbox)

**Ожидание**

- [ ] Уходит в `BUILD` / `SANDBOX`
- [ ] При успехе sandbox → `WAITING_APPROVAL`
- [ ] **Approve / Deploy** доступна

Для реального HTTP к OpenWeather на стенде нужен секрет в sandbox, например:

```yaml
# в compose / env sandbox-runtime
SECRET_OPENWEATHER_API_KEY: <key>
```

Без ключа sandbox может завершиться ошибкой auth — это **не** регресс Research/Manifest, если Manifest уже корректный на шаге 2.3.

---

## 3. Контрольный путь: YAML без Research

1. **From manifest YAML** → Echo REST sample → Create  
2. Start pipeline  

**Ожидание**

- [ ] `RESEARCH` сразу `SUCCESS` (skip)
- [ ] Сразу уходит в sandbox/build без questionnaire
- [ ] Manifest = то, что вставили

Так проверяем, что research-gate не ломает старый ops-путь.

---

## 4. Sync Research API (без UI, диагностика)

Если UI сомнителен — тот же OpenAPI через sync:

```http
POST http://<host>:8084/api/study
Authorization: Bearer <jwt from platform login>
Content-Type: application/json

{
  "openapiInline": "<yaml>",
  "userIntent": "Poll current weather for Moscow every 60 seconds",
  "paramsHints": { "city": "Moscow" },
  "credentialsHints": { "secretRef": "OPENWEATHER_API_KEY" }
}
```

**Ожидание:** `status=SUCCESS`, непустой `manifestYaml`.  
Intent без `every N seconds` → `NEEDS_INPUT` + `questions`.

---

## 5. Observability (если поднят Grafana)

| Проверка | Где |
|----------|-----|
| Логи `platform-api` / `research` | Dashboard **Platform logs** (`diploma-logs`) или Explore Loki `{service="research"}` |
| Latency / requests после sandbox | **Connector performance** (`diploma-connector-perf`) |
| Токены LLM | **LLM token consumption** (`diploma-llm-tokens`) — только если LLM включён |

Токены **не появятся** при OpenAPI-only (`APP_LLM_ENABLED=false`). Это нормально.

Чтобы проверить токены на стенде:

```yaml
# research service env
APP_LLM_ENABLED: "true"
APP_LLM_API_KEY: <openrouter-key>
```

и прогнать путь с `docsText` (без openapiInline) либо любой LLM-ролью в extract.

В UI detail: блок **Performance & tokens** + ссылки в Grafana.

---

## 6. Что считать «зелёным» на стенде

Минимум для приёмки Research UI:

1. Create from documentation → draft connector  
2. Start → `WAITING_INPUT` + вопросы  
3. Answer `60s` → Research SUCCESS  
4. Manifest на UI = сгенерированный (не draft)  
5. YAML-путь по-прежнему стартует без Research questionnaire  

Расширенно: sandbox → approval; Grafana logs; LLM token series при включённом OpenRouter.

---

## 7. Быстрый troubleshooting

| Симптом | Куда смотреть |
|---------|----------------|
| Pipeline висит на RESEARCH RUNNING | `docker compose logs research`; Redis streams `platform.commands` / `platform.facts` |
| Нет формы вопросов | Refresh detail; SSE disconnect → warning в UI; `GET /api/connectors/{id}/pipeline` поле `research.questions` |
| Manifest остался draft после SUCCESS | platform не применил `manifestYaml` из `research.finished`; логи `platform-api` |
| 401 на API | JWT / `APP_JWT_SECRET` одинаковый у platform и research |
| Sandbox fail после хорошего Manifest | секреты `SECRET_*`, digest/MinIO, образ `diploma/connector-runner:local` |
| Grafana пустой | `analytics` + ClickHouse; метрики появляются после telemetry событий |

---

## 8. Вне скоупа этой проверки

- Генерация Java SDK / AI_GENERATE codegen  
- Deploy в prod cluster  
- Multi-tenant auth beyond MVP admin  
