DELETE FROM pipeline_logs
WHERE (payload_json -> 'payload' ->> 'eventType' IS NOT NULL AND payload_json -> 'payload' ->> 'topic' IS NOT NULL)
   OR (payload_json -> 'payload' ->> 'name' IS NOT NULL
       AND payload_json -> 'payload' ->> 'kind' IS NOT NULL
       AND payload_json -> 'payload' ->> 'source' IS NOT NULL);
