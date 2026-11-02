ALTER TABLE connector_versions
    ADD COLUMN research_input_json JSONB,
    ADD COLUMN research_status VARCHAR(32),
    ADD COLUMN research_result_uri TEXT,
    ADD COLUMN research_api_model_digest VARCHAR(71),
    ADD COLUMN research_manifest_digest VARCHAR(71);

-- Existing YAML / imported versions are treated as already researched for pipeline gate.
UPDATE connector_versions
SET research_status = 'SUCCESS'
WHERE research_status IS NULL
  AND content_digest IS NOT NULL
  AND content_digest NOT LIKE 'sha256:pending%';
