# Research Service (independent)

Отдельный сервис Research Agent — **не** модуль reactor `diploma-platform`.

- Вход продукта: Redis `platform.commands` → `research.start`
- Выход: `platform.facts` → `research.finished` (`SUCCESS` | `NEEDS_INPUT` | `FAILED`)
- Sync eval: `POST /api/study` (порт `8084`)
- Codegen / `AI_GENERATE` — **другой** сервис

## Сборка

Сначала контракты событий из монорепо:

```powershell
$env:JAVA_HOME = "C:\Program Files\Microsoft\jdk-21.0.11.10-hotspot"
& "D:\tools\apache-maven-3.9.11\bin\mvn.cmd" -f D:\diploma\pom.xml -pl modules/common-events -am install -DskipTests
& "D:\tools\apache-maven-3.9.11\bin\mvn.cmd" -f D:\diploma\services\research\pom.xml test
```

## Redis

По умолчанию `app.research.redis.enabled=true`. Consumer group: `research`.

## Compose

Сервис `research` в корневом `docker-compose.yml` (context = корень репо).
