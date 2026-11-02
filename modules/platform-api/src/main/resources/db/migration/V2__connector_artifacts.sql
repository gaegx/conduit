ALTER TABLE connector_versions
    ADD COLUMN content_digest VARCHAR(71),
    ADD COLUMN artifact_uri TEXT,
    ADD COLUMN package_kind VARCHAR(32) NOT NULL DEFAULT 'MANIFEST',
    ADD COLUMN manifest_yaml TEXT;

-- Legacy rows (if any): mark as postgres-backed until re-exported.
UPDATE connector_versions
SET manifest_yaml = manifest_json::text,
    content_digest = 'sha256:legacy-unverified',
    artifact_uri = 'legacy://postgres/' || id::text
WHERE content_digest IS NULL;
