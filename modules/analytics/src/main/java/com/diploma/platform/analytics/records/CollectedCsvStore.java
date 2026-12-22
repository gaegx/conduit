package com.diploma.platform.analytics.records;

public interface CollectedCsvStore {

    String put(String key, byte[] csv);

    String uri(String key);
}
