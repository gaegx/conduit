# Connector parameter chat

**Date:** 2026-12-21  
**Status:** approved  
**Scope:** ask for missing required connector parameters in a per-connector chat, write the answer into the connector, and rerun a failed pipeline

## Goal

A connector does not reach sandbox with an unresolved required value such as `{base_code}` or a missing `latitude`. The system fills the value from context when it can. Otherwise it asks in that connector's chat, offers choices, writes the answer into a new version, and restarts the pipeline when the previous run failed on that parameter.

## Decisions

- Each connector has its own chat on the connector page.
- The chat asks whenever a required parameter is still unresolved: during creation and after a sandbox failure.
- Before asking, the system resolves the value from context: connector name, user intent, OpenAPI default or enum, existing `paramsHints`, and a place name when the parameter is a coordinate.
- The system does not invent a city or currency when context has none.
- A question shows choices from the OpenAPI enum or examples, plus short choices from context, and accepts a custom answer.
- An answer immediately updates the connector and creates a new version.
- If the latest execution failed because of that missing parameter, the new version starts a new pipeline automatically.
- If the connector has not been run yet, the new version is only saved.
- A live runner keeps the previous digest until the new run is approved and deployed.
- Secrets are not asked in the chat and are not written into chat history.
- Manual YAML editing stays available. A saved URL may still contain a path template until the chat or a later edit resolves it. Starting the pipeline with an unresolved required parameter is rejected, and the chat asks instead of letting sandbox fail.

## When a parameter is unresolved

A required parameter is unresolved when any of these is true:

- The manifest URL, path, query, or body still contains an OpenAPI path template such as `{base_code}`.
- The manifest refers to `{{params.name}}` and `paramsHints` has no non-blank value for `name`.
- A required OpenAPI parameter of the selected operation has no value in the manifest and no hint.

Auth secrets are not parameters for this check. A missing secret is reported separately.

## Resolution order

For each unresolved parameter the system tries, in order:

1. An existing non-blank `paramsHints` value.
2. A value stated in the connector name or user intent, when it matches the parameter. `USD` in the connector name fills `base_code`.
3. An OpenAPI `default`, or a single enum value.
4. For `latitude` and `longitude`, geocoding when the intent or connector name contains a place.

If none of these yields one unambiguous value, the chat asks.

## Chat flow

The connector page loads the chat history and the current open question, if any.

`GET /api/connectors/{id}/chat` returns messages and the open question.

`POST /api/connectors/{id}/chat/answers` accepts `{ "questionId": "...", "value": "..." }`.

- An empty value returns `400` and changes nothing.
- An answer to a question that is no longer open returns `409`.
- A valid answer writes the value, creates a new manifest version when the manifest changes, and appends the question and answer to the chat.
- If other required parameters are still unresolved, the response includes the next question.
- If the previous execution failed on the resolved parameter and no required parameter remains, the API starts a new pipeline for the new version.

The owner of the connector can read and answer the chat. Other users cannot.

## Manifest update

The answer is stored in `paramsHints`.

If the manifest contains `{name}` or `{{params.name}}` for that parameter, the stored manifest keeps a runtime placeholder `{{params.name}}` and the hint supplies the value. A raw OpenAPI template such as `{base_code}` is rewritten to `{{params.base_code}}` so the runner substitutes the hint.

The new version follows the existing manifest-save rules: same `metadata.id`, canonical YAML, SHA-256 digest, copied secrets, and no deploy from GitHub HEAD. An identical digest does not create another version.

## Chat storage

Messages belong to the connector, not to one execution.

Each message stores:

- connector id
- role: `system` or `user`
- text
- optional question id, parameter name, and choices
- created time

The raw value of a secret is never stored in a message.

## Interface

- The connector page shows the chat beside the pipeline.
- While a required parameter is open, Start is unavailable and the chat shows the current question.
- A question shows the prompt, choice buttons, and a field for a custom answer.
- After an answer, the chat shows the stored value and whether a new version was created.
- If a secret is missing, the chat says to add it in the connector secrets block and does not show a secret input.
- If an automatic rerun fails for a reason other than a missing parameter, the chat shows the run error and does not repeat the same parameter question.
- English and Russian labels are added for the chat.

## Errors

| Case | Result |
| --- | --- |
| Context gives one unambiguous value | Value written, no question |
| Context gives no value or several possible values | Chat asks |
| Empty answer | `400`, connector unchanged |
| Answer to a closed question | `409`, connector unchanged |
| Missing secret | Chat points to secrets, pipeline does not treat the secret as a chat parameter |
| Unresolved parameter at pipeline start | Start rejected, chat opens the question |
| Rerun fails for another reason | Chat shows the run error |

## Testing

- `USD` with URL `https://open.er-api.com/v6/latest/{base_code}` and no currency in context opens a chat question with choices. After `USD`, the stored manifest uses `{{params.base_code}}`, `paramsHints.base_code` is `USD`, and a new version exists.
- A connector named `USD` with the same template receives `base_code=USD` without a question.
- Open-Meteo without coordinates and without a place asks for a place or coordinates and does not start sandbox with `Missing param: latitude`.
- A missing `OPENWEATHER_API_KEY` does not add a secret field to the chat.
- After an answer that fixes a sandbox parameter failure, a new pipeline starts automatically.
- An empty answer leaves the connector unchanged.
- A focused UI test covers the chat question, a choice button, and the custom answer field.

## Out of scope

- Asking for secret values in the chat.
- Changing a verified account email, password reset, or mail.
- Editing GitHub as the runtime source of a connector.
- Replacing the manual YAML editor.
- Stopping a live runner when the chat creates a new version.
