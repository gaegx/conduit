# Connector manifests

Canonical authoring format is **YAML** (`connector.diploma/v1`). See [docs/design/connector-manifest-v1.md](../../../../docs/design/connector-manifest-v1.md).

| File | Role |
|------|------|
| `openweather-current.yaml` | Reference real API (OpenWeather) |
| `echo-rest.yaml` | Manifest v1 sample (Postman Echo) |
| `echo-rest.json` | **Legacy** sample still used by current UI/tests until YAML ingest lands |

Do not commit plaintext API keys. Use `{{secrets.*}}` and `secretRef`.
