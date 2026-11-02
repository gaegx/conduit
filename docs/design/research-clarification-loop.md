# Research — цикл уточнения (схема)

Дополнение к [research-service-internals.md](research-service-internals.md).  
Кодген **не** входит в этот цикл.

```mermaid
stateDiagram_v2
  [*] --> Acquire
  Acquire --> Study
  Study --> GapCheck
  GapCheck --> NeedsInput: blocking_gap_или_low_confidence
  GapCheck --> Compose: достаточно_evidence
  NeedsInput --> AwaitUser: questions.json_и_WAITING_INPUT
  AwaitUser --> Study: answers_plus_priorResultUri
  Compose --> Critic
  Critic --> NeedsInput: fixable
  Critic --> PackSuccess: pass
  Critic --> Failed: hard
  PackSuccess --> [*]: research.finished_SUCCESS
  Failed --> [*]: research.finished_FAILED
  note right of PackSuccess
    Manifest pack → AI_GENERATE
    (другой сервис)
  end note
```

```mermaid
sequenceDiagram
  actor User
  participant Platform as platform_api
  participant Research as api_study
  participant S3 as MinIO

  User->>Platform: docs + intent
  Platform->>Research: research.start
  Research->>S3: evidence
  Research->>Platform: research.finished NEEDS_INPUT + questions
  Platform-->>User: questionnaire
  User->>Platform: answers
  Platform->>Research: research.start + answers + priorResultUri
  Research->>S3: pack SUCCESS
  Research->>Platform: research.finished SUCCESS
  Note over Platform: дальше AI_GENERATE читает pack
```
