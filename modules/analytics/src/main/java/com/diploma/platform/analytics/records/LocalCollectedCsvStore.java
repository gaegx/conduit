package com.diploma.platform.analytics.records;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(prefix = "app.artifacts", name = "type", havingValue = "local", matchIfMissing = true)
public class LocalCollectedCsvStore implements CollectedCsvStore {

    private final Path root;

    public LocalCollectedCsvStore(@Value("${app.artifacts.local-root:./data/artifacts}") String localRoot) {
        this.root = Path.of(localRoot);
    }

    @Override
    public String put(String key, byte[] csv) {
        Path target = root.resolve(key);
        try {
            Files.createDirectories(target.getParent());
            Files.write(target, csv);
            return target.toAbsolutePath().toString();
        } catch (IOException ex) {
            throw new IllegalStateException("Failed to write collected CSV " + key, ex);
        }
    }

    @Override
    public String uri(String key) {
        return root.resolve(key).toAbsolutePath().toString();
    }
}
