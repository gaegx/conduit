# API Study Service (superseded)

**Status:** superseded — implementation moved to independent [`services/research`](../../services/research)  
**See:** [research-agent.md](research-agent.md), [research-service-internals.md](research-service-internals.md)

`modules/api-study` was removed from the `diploma-platform` reactor. Product Research (Redis worker + sync `POST /api/study` on port **8084**) lives outside the monolith.

## Historical I/O (still valid on Research sync API)

Request / response shapes, ApiModel schema, Manifest compose rules, and eval fixtures under `fixtures/api-study/` remain the contract baseline. Prompts now ship with the Research service at `services/research/src/main/resources/prompts/research/`.
