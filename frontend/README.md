# Diploma Platform Frontend

Vite React TypeScript app for the MVP control plane.

## Run

### Docker Compose (preferred on stand)

```bash
docker compose up -d --build frontend
```

UI: http://localhost:5173 — nginx serves the SPA and proxies `/api` to `platform-api`, `/api/metrics` to `analytics`.

### Vite dev server

```bash
npm install
npm run dev
```

Dev defaults to `http://localhost:8080` / `http://localhost:8082`. Override with:

```bash
VITE_PLATFORM_API_URL=http://localhost:8080
VITE_ANALYTICS_API_URL=http://localhost:8082
VITE_GRAFANA_URL=http://localhost:3001
```

## Authentication

Login uses `POST /api/auth/login` and stores the returned JWT in `localStorage`.
Normal REST calls send it as `Authorization: Bearer <token>`.

## Pipeline SSE

Native `EventSource` cannot set an `Authorization` header. For the MVP,
`usePipelineSse` opens `/api/executions/{executionId}/stream?token=<jwt>`.
The token is therefore visible in the URL while the stream is open; replace this
with a header-capable fetch stream or cookie/session approach before production.
# React + TypeScript + Vite

This template provides a minimal setup to get React working in Vite with HMR and some Oxlint rules.

Currently, two official plugins are available:

- [@vitejs/plugin-react](https://github.com/vitejs/vite-plugin-react/blob/main/packages/plugin-react) uses [Oxc](https://oxc.rs)
- [@vitejs/plugin-react-swc](https://github.com/vitejs/vite-plugin-react/blob/main/packages/plugin-react-swc) uses [SWC](https://swc.rs/)

## React Compiler

The React Compiler is not enabled on this template because of its impact on dev & build performances. To add it, see [this documentation](https://react.dev/learn/react-compiler/installation).

## Expanding the Oxlint configuration

If you are developing a production application, we recommend enabling type-aware lint rules by installing `oxlint-tsgolint` and editing `.oxlintrc.json`:

```json
{
  "$schema": "./node_modules/oxlint/configuration_schema.json",
  "plugins": ["react", "typescript", "oxc"],
  "options": {
    "typeAware": true
  },
  "rules": {
    "react/rules-of-hooks": "error",
    "react/only-export-components": ["warn", { "allowConstantExport": true }]
  }
}
```

See the [Oxlint rules documentation](https://oxc.rs/docs/guide/usage/linter/rules) for the full list of rules and categories.
