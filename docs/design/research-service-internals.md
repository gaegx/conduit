# Research Service — внутреннее проектирование

**Статус:** design freeze (решения §16 приняты; реализация по срезам §15); LLM — OpenRouter  
**Размещение:** независимый сервис [`services/research`](../../services/research) (не модуль reactor монолита)  
**Связанные документы:** [research-agent.md](research-agent.md) (pipeline / владение / события), [api-study-service.md](api-study-service.md) (historical I/O), [connector-artifact-trust.md](connector-artifact-trust.md)  
**Вне этого документа:** реализация JAVA_SDK / codegen, sandbox runner, web-search crawl

---

## 1. Миссия и жёсткие границы

| В зоне Research | Вне зоны |
|-----------------|----------|
| Получить источники, evidence, ApiModel, draft Manifest | Генерация кода (`AI_GENERATE` / JAVA_SDK) |
| Поиск gaps + структурированные вопросы (`NEEDS_INPUT`) | Свободный multi-turn чат как основной UX |
| Critic + research pack в object storage | Deploy / sandbox execution |
| Compose Manifest для `http` + `websocket` (v1) | Compose `sse` / `grpc` / `mqtt` |
| Цитаты, digests, confidence | Выдумывание API без evidence |

**Инвариант:** codegen и следующие стадии pipeline видят результат Research **только** при `status=SUCCESS`.  
`NEEDS_INPUT` — **жёсткий стоп**: без промоции Manifest, без `AI_GENERATE`.

```text
Доки пользователя ──► RESEARCH (этот сервис) ──► Manifest pack ──► AI_GENERATE (другой)
                           ▲                          │
                           └── цикл NEEDS_INPUT ──────┘ (без SUCCESS pack)
```

---

## 2. Форма рантайма (`services/research`)

Независимый сервис (свой `pom.xml`, не reactor монолита). Sync `POST /api/study` — **eval/dev harness** на том же ядре (`mode=SYNC`).

Продуктовый путь:

```text
Redis platform.commands
  → ResearchCommandConsumer (group: research)
    → ResearchOrchestrator.run(Job)
      → стадии (§4)
    → FactPublisher → platform.facts (research.finished)
```

Пакеты:

```text
com.diploma.platform.research
  messaging/          # ResearchCommandConsumer, FactPublisher
  gap/                # GapDetector, QuestionBuilder
  pipeline/           # OpenAPI parser, selector, composer, critic
  llm/ openapi/ github/ api/
  ResearchOrchestrator, AnswerApplier, …
```

Ключ идемпотентности: `(execution_id, attempt)` из envelope. Тот же `execution_id` + уже есть SUCCESS pack → перепубликовать finished fact, не ходить в сеть заново.  
После `NEEDS_INPUT` — **новая команда** с merged `research_input` (ответы добавлены); URI evidence с прошлой попытки переиспользуются, если digests валидны.

---

## 3. Рабочее состояние: `ResearchContext`

Один in-memory объект на job; опциональный snapshot в pack как `context.json` для отладки.

```text
ResearchContext
  identity: tenantId?, connectorId, versionId, executionId
  input: ResearchInput                    # из research.start + merged answers
  answers: Map<questionId, Answer>        # последние ответы пользователя
  classification: Classification          # тип материала + намёки на transport
  evidence: List<EvidenceRef>             # блобы уже в MinIO
  apiModel: ObjectNode | null             # partial → complete
  selectedOperationIds: List<String>
  gaps: List<Gap>
  questions: List<Question>               # только при NEEDS_INPUT
  manifestYaml: String | null
  warnings: List<String>
  confidence: double
  outcome: RUNNING | NEEDS_INPUT | SUCCESS | FAILED
  error: ErrorInfo | null
```

### 3.1 `ResearchInput` (payload команды)

Расширение текущего study request; аддитивные поля для async + ответов:

```json
{
  "sourceUrl": null,
  "openapiUrl": null,
  "openapiInline": null,
  "asyncapiUrl": null,
  "asyncapiInline": null,
  "docsText": null,
  "githubSource": null,
  "userIntent": "...",
  "paramsHints": {},
  "credentialsHints": {},
  "transportHint": null,
  "answers": {
    "q_base_url": { "value": "https://api.example.com" }
  },
  "priorResultUri": null
}
```

`priorResultUri`: выставляет platform при resume, чтобы worker поднял индекс evidence без refetch.

### 3.2 Evidence

Каждый fetched/normalized blob:

| Поле | Смысл |
|------|--------|
| `evidenceId` | uuid |
| `kind` | `openapi` / `asyncapi` / `html` / `markdown` / `raw` / `user_answer` |
| `sourceUri` | исходный URL или `inline:` / `answer:q_id` |
| `contentDigest` | `sha256:…` |
| `objectUri` | `s3://…/evidence/{digest}` |
| `mediaType` | например `application/json` |
| `fetchedAt` | ISO-8601 |

**Правило:** поля ApiModel, влияющие на Manifest (`baseUrl`, path/channel, имя auth, обязательные params), обязаны ссылаться хотя бы на один `evidenceId` (или явный `user_answer`). Нет citation → gap или fail критика.

---

## 4. Внутренняя машина стадий

```text
LOAD_PRIOR?
  → ACQUIRE
  → CLASSIFY
  → DISCOVER
  → FETCH
  → NORMALIZE
  → EXTRACT_PARSE     # OpenAPI и/или AsyncAPI и/или LLM docs
  → MERGE
  → APPLY_ANSWERS     # ответы → model/hints
  → SELECT
  → GAP_CHECK ──────► NEEDS_INPUT (partial pack + fact) ──► стоп
  │
  ▼
  COMPOSE
  → CRITIC
      ├─ reject fixable → GAP_CHECK / опционально RETRY_COMPOSE (макс. 1)
      ├─ reject hard    → FAILED
      └─ pass           → PACK → SUCCESS
```

| Стадия | Детерминирована? | Заметки |
|--------|------------------|---------|
| ACQUIRE | да | Валидация input; resolve `priorResultUri` |
| CLASSIFY | LLM small + rules | openapi / asyncapi / html_docs / mixed / nl_only; семейство transport |
| DISCOVER | rules + LLM hints | Ссылки на `openapi.json`, `asyncapi`, swagger UI, `wss://` |
| FETCH | да | HTTP GET, SSRF-guard, лимиты size/time/redirect |
| NORMALIZE | да | HTML→text/md, truncate + chunk map как evidence |
| EXTRACT_PARSE | смешанно | Парсеры OpenAPI/AsyncAPI; LLM `03-docs-extract` |
| MERGE | да | Спека побеждает; docs закрывают gaps; конфликты → warnings |
| APPLY_ANSWERS | да | question id → поля model / hints |
| SELECT | rules (+ LLM если огромная спека) | Одна primary operation (v1); intent + transportHint |
| GAP_CHECK | **сначала да** | §5; LLM-вопросы только если всё ещё слабо |
| COMPOSE | да (v1) | Расширение `ManifestComposer`; ветка WS |
| CRITIC | schema + LLM | Schema Manifest + запрет выдумки |
| PACK | да | Research pack; digests |

Прогресс-факты (опционально v1.1): `research.progress` со `stage` — в первом срезе не обязательны; platform может показывать только `RUNNING`.

---

## 5. Gaps и вопросы пользователю

### 5.1 Политика

1. Сначала **детерминированный** `GapDetector` по ApiModel + input + selected ops.  
2. Есть **blocking** gap → собрать questions → `NEEDS_INPUT` (LLM questioner не звать).  
3. Иначе если `confidence < threshold` (по умолчанию `0.7`) или critic вернул fixable reject → **LLM QuestionBuilder** (ограничено, max N вопросов).  
4. Мягкие warnings сами по себе не блокируют.

### 5.2 Blocking gaps (каталог v1)

| Код gap | Условие | Тип вопроса |
|---------|---------|-------------|
| `SOURCE_AMBIGUOUS` | Несколько найденных URL спеки, ни один не выбран | `choice` |
| `BASE_URL_MISSING` | Нет `api.baseUrl` / не URI | `text` (URL) |
| `WSS_URL_MISSING` | Выбран websocket, нет wss URL | `text` (URL) |
| `TRANSPORT_AMBIGUOUS` | И HTTP polling, и WS подходят под intent | `choice` http\|websocket |
| `OPERATION_AMBIGUOUS` | Selector даёт >1 с равным score | `choice` operation ids |
| `AUTH_SECRET_REF` | Auth ≠ none и нет `secretRef` / hint | `text` |
| `POLLING_INTERVAL` | HTTP polling и нет interval в intent/hints/docs | `text` duration |
| `WS_CHANNEL` | WS выбран, channel/message type неясен | `choice` или `text` |
| `NO_CONNECTOR_CANDIDATE` | Нет op с candidate polling/websocket | `choice` или fail |

Неблокирующие примеры: неизвестный rate-limit, нет default у optional params, шум языка документации.

### 5.3 Схема вопроса

```json
{
  "id": "q_transport",
  "gap": "TRANSPORT_AMBIGUOUS",
  "kind": "choice",
  "prompt": "Документация описывает REST и WebSocket. Что собираем в коннектор?",
  "options": ["http", "websocket"],
  "required": true,
  "target": { "field": "transportHint" }
}
```

`target.field` — стабильный путь в `ResearchInput` / patch ApiModel, который понимает `APPLY_ANSWERS` (без свободного JSON-merge от модели).

### 5.4 Ответы и resume

Platform кладёт answers в version (`research_input_json.answers`), ставит `RUNNING`, снова публикует `research.start` с полным input + `priorResultUri`.

Worker:

1. LOAD_PRIOR — индекс evidence.  
2. APPLY_ANSWERS до SELECT/GAP_CHECK.  
3. Не делать FETCH для уже известных digests, если ответ не меняет source URL.

**Макс. раундов уточнения:** 3 (enforcement на platform). Превышение → `FAILED` с `error.code=NEEDS_INPUT_EXHAUSTED`.

---

## 6. Transport-aware ApiModel (аддитивно)

Сейчас у `operations[]` обязательны HTTP `method` + `path`. Расширяем без ломки golden HTTP-фикстур:

```json
{
  "id": "op_id",
  "transport": "http",
  "method": "GET",
  "path": "/v1/x",
  "connectorCandidate": "polling",
  "citations": ["ev_…"]
}
```

Операция WebSocket:

```json
{
  "id": "quotes_stream",
  "transport": "websocket",
  "method": "WS",
  "path": null,
  "channel": "/v1/quotes",
  "url": "wss://api.example.com/v1/quotes",
  "messages": [
    { "direction": "subscribe", "name": "subscribe", "payloadSchema": {} },
    { "direction": "receive", "name": "quote", "payloadSchema": {} }
  ],
  "connectorCandidate": "websocket",
  "citations": ["ev_…"]
}
```

Правила schema:

- `transport` обязателен; при отсутствии default `http` (совместимость).  
- если `transport=http` → `method` ∈ HTTP verbs, `path` обязателен.  
- если `transport=websocket` → `method=WS`, нужны `url` или (`api.baseUrl` + `channel`).  
- неподдерживаемые transport из спеки → warning + исключение из SELECT.

Compose Manifest:

- HTTP → текущий `spec.transport: http` + `source` + `polling`.  
- WebSocket → `spec.transport: websocket` + `source.url` (wss) + subscribe/map по [connector-manifest-v1.md](connector-manifest-v1.md) (дописать reserved-секцию в том же change set, что и schema).

---

## 7. Compose и critic

### Compose

- **Детерминированный composer — источник истины для v1** (текущий `ManifestComposer`).  
- LLM-промпт (`04-manifest-compose`) — опциональный fallback / будущее; для SUCCESS не обязателен, если детерминированный путь сработал.  
- WS compose: новая ветка в composer.  
- **Решение на freeze:** Research **может** отдать SUCCESS на валидном WS Manifest; sandbox не стартует, пока нет runner (gate на platform), это не gate Research.

### Critic

Порядок:

1. Parse YAML + валидация Manifest schema.  
2. Cross-check: каждый URL/path/channel в Manifest есть в ApiModel + evidence (или `user_answer`).  
3. Secrets: без plaintext ключей.  
4. Опционально LLM `05-critic` на семантические дыры.

Исходы: `PASS` | `RETRY_COMPOSE` (один раз) | `NEEDS_INPUT` (fixable gaps) | `FAIL`.

---

## 8. Research pack (object storage)

Раскладка (по возможности content-addressed):

```text
research/{connectorId}/{executionId}/
  pack.json                 # индекс + outcome + digests
  api-model.json
  manifest.yaml             # только при SUCCESS (на NEEDS_INPUT нет или stub)
  questions.json            # только при NEEDS_INPUT
  evidence-index.json
  evidence/{sha256}         # сырые/нормализованные блобы
  context-snapshot.json     # опционально, debug
```

`pack.json` (SUCCESS):

```json
{
  "status": "SUCCESS",
  "apiModelDigest": "sha256:…",
  "manifestDigest": "sha256:…",
  "confidence": 0.86,
  "selectedOperationIds": ["getCurrentWeather"],
  "warnings": [],
  "evidenceIndexDigest": "sha256:…"
}
```

`AI_GENERATE` читает **только** этот pack (через `research_result_uri` + digests на version). Повторно в доки не ходит.

При `NEEDS_INPUT` partial pack всё равно грузится (дешёвый resume); `manifest.yaml` нет; есть `questions.json`.

---

## 9. Контракт событий (детали)

Как у sandbox: consume `EventEnvelope` из `platform.commands`, publish в `platform.facts`.

### `research.start` (`EventType.RESEARCH_START`, stage `RESEARCH`)

Payload: `{ "tenantId", "input": ResearchInput, "round": 0 }`.

### `research.finished` (`EventType.RESEARCH_FINISHED`, stage `RESEARCH`)

```json
{
  "status": "SUCCESS | FAILED | NEEDS_INPUT",
  "round": 0,
  "resultUri": "s3://…/pack.json",
  "apiModelDigest": "sha256:…|null",
  "manifestDigest": "sha256:…|null",
  "manifestYaml": null,
  "apiModel": null,
  "questions": null,
  "warnings": [],
  "confidence": 0.0,
  "selectedOperationIds": [],
  "error": null
}
```

Политика на шине:

- Основные поля — **digests + `resultUri`**; большой YAML/JSON на шину можно не класть (platform читает pack). Для local/dev inline `manifestYaml` / `apiModel` допустимы под лимитом (например 256 KiB).  
- `NEEDS_INPUT` → `questions` inline (маленькие) + `resultUri` partial pack.  
- `FAILED` → `error: { "code", "message", "retriable" }`.

Маппинг на platform (как в research-agent.md):

| status | execution / stage |
|--------|-------------------|
| SUCCESS | RESEARCH=SUCCESS → старт `AI_GENERATE` |
| NEEDS_INPUT | WAITING_INPUT; UI questionnaire |
| FAILED | FAILED; retry = новый research round |

---

## 10. LLM: OpenRouter + ChatGPT (OpenAI)

Провайдер — **OpenRouter**; семейство моделей — **ChatGPT / OpenAI** (не Claude/Gemini в v1).

| Параметр | Default (OpenRouter id) | Роль |
|----------|-------------------------|------|
| `app.llm.base-url` | `https://openrouter.ai/api/v1` | — |
| `app.llm.api-key` | OpenRouter key (`APP_LLM_API_KEY`) | — |
| `app.llm.models.fast` | `openai/gpt-4o-mini` | classify, discover, QuestionBuilder |
| `app.llm.models.extract` | `openai/gpt-4o` | HTML/NL → ApiModel |
| `app.llm.models.critic` | `openai/gpt-4o-mini` | семантический critic |
| Compose Manifest | без LLM | детерминированный composer |

Опционально для OpenRouter: `HTTP-Referer` / `X-Title`. Смена версии ChatGPT = другой OpenRouter id в env (`openai/gpt-4.1`, `openai/gpt-5`, …), клиент тот же.

---

## 11. SSRF, лимиты, безопасность

| Контроль | Default (продукт) |
|----------|-------------------|
| URL | только http/https; block link-local, private, metadata IP, пока `app.research.allowPrivate=true` (dev) |
| Redirects | max 3 |
| Размер тела | 2 MiB на fetch |
| Таймауты | 10s connect / 30s read |
| Параллельные fetch | max 4 на job |
| LLM | classify + extract (+ опц. questions/critic); budget cap на job |
| Secrets | не логировать; не класть сырые секреты в evidence (только имена/hints) |

---

## 12. Соответствие сегодняшнему `StudyService`

| Сейчас | Внутри Research |
|--------|-----------------|
| `buildApiModel` | ACQUIRE…MERGE |
| `OperationSelector` | SELECT |
| _(нет)_ | GAP_CHECK + questions |
| `ManifestComposer` | COMPOSE |
| `ManifestCritic` | CRITIC |
| GitHub publish в study | **не** на пути SUCCESS Research — export остаётся у platform/GitHub API после artifact SoT |
| `POST /api/study` | тонкая обёртка: orchestrator SYNC → StudyResponse; при gaps — `422` + questions |

Рекомендация переходного периода: sync helper отдаёт `200` только при эквиваленте SUCCESS; gaps → `422` с payload вопросов (для eval harness).

---

## 13. Таксономия ошибок

| Код | Когда |
|-----|--------|
| `INPUT_INVALID` | Нет usable source |
| `FETCH_FAILED` | Сеть/HTTP после retries |
| `SSRF_BLOCKED` | Сработал guard |
| `PARSE_FAILED` | OpenAPI/AsyncAPI не читается |
| `LLM_UNAVAILABLE` | Docs path нужен LLM, он выключен/лежит |
| `NO_CANDIDATE` | Нечего выбрать |
| `CRITIC_REJECT` | Hard fail после retry |
| `NEEDS_INPUT_EXHAUSTED` | Больше max rounds |
| `INTERNAL` | Неожиданное |

---

## 14. Стратегия тестов

1. **Unit:** каталог GapDetector, APPLY_ANSWERS, ветки WS vs HTTP compose, SSRF.  
2. **Golden:** OpenWeather OpenAPI → стабильные digests SUCCESS pack.  
3. **Docs snippet:** LLM опционально (`@EnabledIf`); вопросы, если вырезан baseUrl.  
4. **Contract:** `research.start` → fake LLM/parser → форма `research.finished`.  
5. **Resume:** prior evidence + ответ на `BASE_URL_MISSING` → SUCCESS без второго fetch.  
6. **E2E smoke:** gate RESEARCH до generate (расширить `e2e-smoke.ps1`).

---

## 15. Срезы реализации (после approve дизайна)

1. Schemas: ApiModel transport + Question/Gap JSON Schema в `schemas/` — **done**.  
2. Sync Research core: `ResearchOrchestrator` + `GapDetector` + `QuestionBuilder` + `AnswerApplier`; `POST /api/study` → `200` / `422 NEEDS_INPUT` — **done** (`services/research`).  
3. Redis consumer/publisher (group `research`) — **done** (`services/research`).  
4. Pack writer (local + S3 как у platform artifacts).  
5. Platform: API ответов WAITING_INPUT + requeue.  
6. UI questionnaire.  
7. Excalidraw: цикл Study ↔ NeedsInput ↔ Pack.  
8. Только потом: codegen-сервис читает pack (отдельный design).

---

## 16. Решения freeze (принято)

| # | Решение |
|---|---------|
| 1 | WS Manifest без runner → Research **может** `SUCCESS`; runtime gate на platform |
| 2 | Facts: **URI + digests** основные; inline YAML/JSON только под лимитом (256 KiB) |
| 3 | Sync `POST /api/study` при gaps → **`422` + questions** |
| 4 | Порог confidence → **`0.7`** |
| 5 | Max раундов уточнения → **`3`** |
| 6 | LLM → **OpenRouter** + семейство **ChatGPT (OpenAI)**; fast=`gpt-4o-mini`, extract=`gpt-4o`, critic=`gpt-4o-mini` |

Контракты JSON Schema: [`schemas/api-model.schema.json`](../../schemas/api-model.schema.json), [`schemas/research-question.schema.json`](../../schemas/research-question.schema.json), [`schemas/research-pack.schema.json`](../../schemas/research-pack.schema.json), [`schemas/research-finished.schema.json`](../../schemas/research-finished.schema.json).
