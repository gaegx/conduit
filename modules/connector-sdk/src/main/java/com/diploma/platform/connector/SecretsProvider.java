package com.diploma.platform.connector;

import java.util.Optional;

/**
 * Resolves secret references from the runtime secret store / env.
 * Implementations must never log returned values.
 */
@FunctionalInterface
public interface SecretsProvider {

    Optional<String> get(String secretRef);
}
