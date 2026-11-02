# Connector artifact trust model

**Status:** accepted; implemented (Flyway V2, artifact store local/S3, digest on create, runtime verify, GitHub export/import)  
**Scope:** where connector artifacts live, what GitHub is for, how deploy stays safe if a user rewrites files in their repo

---

## Problem

Users may export connectors to **their** GitHub. That is valuable for collaboration. It is **not** safe to treat `git HEAD` as the runtime source of truth: anyone with push access can rewrite the connector into malicious URLs or (later) malicious code.

---

## Decision

| Role | Store | Trusted for execution? |
|------|--------|-------------------------|
| Canonical connector version | Postgres `connector_versions` | Yes (after validate) |
| Immutable approved package | Object storage (S3/MinIO) by digest | Yes — **only** path for sandbox/deploy |
| GitHub (user repo) | Export / import / PR | **No** — collaboration only |
| Secrets | Platform secret store / `SECRET_*` | Never in Git or S3 plaintext |

**GitHub = human copy. Platform = trust boundary.**

```mermaid
flowchart LR
  study[api_study]
  platform[platform_api]
  pg[(Postgres)]
  s3[(ObjectStorage)]
  gh[UserGitHub]
  runtime[sandbox_runtime]

  study -->|manifestYaml apiModel| platform
  platform -->|version + digest| pg
  platform -->|put blob by digest| s3
  platform -->|optional export| gh
  gh -->|re-import creates NEW version| platform
  platform -->|start with versionId + digest| runtime
  runtime -->|fetch blob by digest| s3
```

---

## Artifact package (MANIFEST)

For each connector version the platform stores:

```text
connectors/{connectorId}/v{versionNumber}/
  manifest.yaml          # Connector Manifest v1
  api-model.json         # optional but recommended
  README.md              # optional human notes
```

Object key example:

```text
s3://diploma-connectors/{tenantId}/{connectorId}/{versionId}/manifest.yaml
```

Companion metadata in Postgres (additive columns on `connector_versions` or side table):

| Field | Meaning |
|-------|---------|
| `content_digest` | `sha256:` of canonical manifest bytes (UTF-8, normalized) |
| `artifact_uri` | object-storage URI for the package root or manifest |
| `package_kind` | `MANIFEST` now; `JAVA_SDK` later |
| `status` | existing: draft / validated / approved / … |
| `immutable` | already present — approved versions stay frozen |

Digest algorithm: **SHA-256** hex, prefixed `sha256:`.

Canonical bytes for digest = exact `manifest.yaml` blob written to object storage (not pretty-printed differently later). Recompute on read; mismatch → refuse deploy.

---

## Flows

### 1. Study → create version (platform SoT)

1. Research service returns `manifestYaml` (+ `apiModel`) via `research.finished` / sync study.
2. `platform-api` validates (Manifest v1 rules).
3. Insert `connector_versions` row; compute `content_digest`; put package to object storage.
4. Runtime commands carry `versionId` + `content_digest` (not raw mutable JSON alone long-term).

### 2. Export to user GitHub (optional)

- Explicit user action: **Export / Publish to GitHub**.
- Writes the **same** package bytes (same digest) to  
  `connectors/<metadata.id>/…` in their repo.
- Export **does not** change deploy trust. Platform still runs from its blob.

### 3. Re-import from GitHub (untrusted)

1. User points at repo path (or we already know export location).
2. Platform reads files via GitHub API.
3. Re-validate + critic; compute new digest.
4. If digest ≠ current approved → create **new** `connector_versions` row (never mutate approved).
5. Must pass pipeline again: sandbox → approval → only then deployable.

Diff UI: show manifest (and later code) diff vs last approved version.

### 4. Deploy / sandbox

- Allowed inputs: `connectorId` + `versionId` whose status is eligible.
- Executor loads artifact by `artifact_uri` and verifies `content_digest`.
- **Forbidden:** `git pull` / “use latest from GitHub” as deploy source.

---

## Threats and controls

| Threat | Control |
|--------|---------|
| User rewrites GitHub connector to malicious URL | Deploy ignores Git HEAD; re-import needs re-approval |
| Tamper object storage blob | Digest check before start; optionally sign with platform key |
| Secrets in exported repo | Critic rejects plaintext secrets; only `{{secrets.*}}` |
| Confused deputy (platform token pushes malware) | Export uses user OAuth/GitHub App installation with least privilege; never deploy shared platform bot as sole trust |
| Future JAVA_SDK arbitrary code | Same model: build → digest → registry/S3; user git is export; run only platform-built image/jar |

---

## API sketch (platform-api)

```http
POST /api/connectors                    # create from manifestYaml (stores version + digest + blob)
POST /api/connectors/{id}/export/github # push current version package to user repo
POST /api/connectors/{id}/import/github # pull → new version (untrusted) → pending validation
POST /api/connectors/{id}/pipelines     # runs against versionId in platform, not git
```

Research may keep `githubPublish` as a **shortcut export** during study, but production UX should prefer:

1. Study  
2. Create connector on platform (SoT)  
3. Optional export  

If study publishes to GitHub first, platform create must still ingest and digest the same bytes before any pipeline.

---

## Relation to current schema

Today [`V1__init.sql`](../../modules/platform-api/src/main/resources/db/migration/V1__init.sql) has:

- `connector_versions.manifest_json` — keep as queryable SoT mirror  
- `immutable` — keep  

**Next migration (implementation backlog):**

- `content_digest VARCHAR(71) NOT NULL` (e.g. `sha256:` + 64 hex)  
- `artifact_uri TEXT`  
- `package_kind VARCHAR(32) NOT NULL DEFAULT 'MANIFEST'`  
- optional `api_model_json JSONB`

Object storage (MinIO in Compose) lands with the migration work.

---

## Non-goals (this doc)

- GitHub Pull Request UX (direct commit export is acceptable until PR flow)
- Code signing PKI beyond SHA-256 digest (can add Ed25519 platform signatures later)

---

## Summary

Store connector artifacts **in the platform** (Postgres + object storage keyed by digest).  
Use **GitHub only for export/import collaboration**.  
**Never** execute from live user git without a new version, validation, and approval.
