# Product

<!-- impeccable:product-schema 1 -->

## Platform

web

## Users

Primary users are engineers and operators who connect a third-party API and need a running, observable connector without hand-writing the integration service. They arrive from a public marketing site, then sign in to the control plane to create, review, and operate connectors.

A second audience is the same person evaluating the product before login: they need to understand the pipeline, the trust boundary, and what they can do next.

## Product Purpose

Conduit turns an API description into a governed connector. A visitor describes a source from documentation, OpenAPI, a source URL, or a Manifest YAML. The platform researches the source, builds a Manifest, validates it, runs it in a sandbox, applies quality gates, waits for approval, and deploys. Success is a trusted running connector with live pipeline status, secrets that never appear in Git, and telemetry the operator can inspect.

## Positioning

The platform, not the user's Git repository, is the source of truth for execution. Versions are stored with a content digest and executed from that digest. GitHub is export and import only. Research is pipeline stage zero: documentation in, Manifest out, with clarification questions when the source leaves gaps. Connectors run in isolated containers; secrets are stored encrypted and injected at runtime as `SECRET_*`.

## Operating Context

Local and deployed stacks expose a React control plane in front of `platform-api`. Operators sign in, create a connector from documentation or YAML, answer research questions when the pipeline waits for input, watch stage updates, inspect versions, secrets, GitHub export/import, metrics, and logs, then approve, deploy, stop, or roll back.

The public site is the first surface. Sign-in is the action that opens the control plane. The interface is available in English and Russian.

## Capabilities and Constraints

Confirmed:
- Sign-in with username and password; JWT stored in the browser.
- Create a connector from research inputs (OpenAPI inline or URL, documentation text, source URL, intent, parameter and secret hints) or from Manifest YAML.
- Pipeline stages visible in the UI, including live updates, persisted logs, and a short live log window.
- Research clarification when the pipeline status is waiting for input.
- Version list, rollback, stop, approve/deploy.
- Secret refs listed; values never shown back. Runtime injects `SECRET_<REF>`.
- GitHub export blocked while a version is a research draft without a verified digest. Import creates a new version and starts the pipeline on the server.
- Metrics summary with links to Grafana dashboards.

Constraints:
- Do not invent customers, pricing, benchmarks, testimonials, or deployment claims.
- Do not present GitHub as the runtime source of truth.
- Do not show secret values.
- Historical names "Diploma Platform" and repository folder `diploma` are legacy branding. The product name is Conduit.
- Websocket and webhook transports, a Java SDK path, and multi-tenant isolation are not current UI promises.

Open:
- Public signup, billing, and a hosted self-serve cloud are not confirmed. The working entry after the marketing site remains sign-in to the existing control plane.

## Brand Commitments

Product name: Conduit. English descriptor in the page title: Connector Platform. The visitor asked for two language versions of the interface. The public site and control plane follow the category standard of connector and developer-tool products, with Linear, Airbyte, and Temporal as the craft bar.

## Evidence on Hand

Real UI flows, sample OpenAPI for OpenWeather Current, and sample Manifest YAML for Echo REST exist in the frontend. No customer logos, case studies, press, or published performance numbers are on hand. Marketing copy must stay within capabilities above and must not fabricate proof.

## Product Principles

1. Show the pipeline doing its job, not a generic integration slogan.
2. Keep the trust boundary visible: digest and platform storage execute; GitHub collaborates.
3. Secrets stay write-only in the interface.
4. Research may pause for a human answer; the interface must make that pause obvious and completable.
5. English and Russian are equal product languages, not an afterthought toggle with leftover English chrome.

## Accessibility & Inclusion

No product-specific standard was confirmed. The web interface still needs keyboard access, visible focus, readable contrast, language attributes that match the active language, and motion that respects reduced-motion preferences.
