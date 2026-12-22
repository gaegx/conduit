package com.diploma.platform.analytics.records;

import java.util.List;

public final class CollectedCsv {

    private CollectedCsv() {
    }

    public static String render(List<CollectedRecord> records) {
        StringBuilder csv = new StringBuilder("ts,connector_id,execution_id,stage,event_type,topic,payload\n");
        for (CollectedRecord record : records) {
            csv.append(escape(record.ts().toString())).append(',')
                    .append(escape(record.connectorId())).append(',')
                    .append(escape(record.executionId())).append(',')
                    .append(escape(record.stage())).append(',')
                    .append(escape(record.eventType())).append(',')
                    .append(escape(record.topic())).append(',')
                    .append(escape(record.payload()))
                    .append('\n');
        }
        return csv.toString();
    }

    static String escape(String value) {
        String text = value == null ? "" : value;
        if (text.contains(",") || text.contains("\"") || text.contains("\n") || text.contains("\r")) {
            return '"' + text.replace("\"", "\"\"") + '"';
        }
        return text;
    }
}
