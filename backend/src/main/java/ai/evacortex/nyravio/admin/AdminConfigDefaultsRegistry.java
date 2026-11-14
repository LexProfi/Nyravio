/*
 * Nyravio — Open-Source AI Workspace
 *
 * Copyright (c) 2026 Aleksandr Listopad.
 * Developed by EvaCortex Lab.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * You may not use this file except in compliance with the License.
 * You may obtain a copy of the License at:
 *
 *     https://www.apache.org/licenses/LICENSE-2.0
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package ai.evacortex.nyravio.admin;

import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

/**
 * Registry of subsystem-provided default values for admin configuration keys.
 *
 * <p>Each subsystem registers a supplier that produces the default {@link JsonNode}
 * for its configuration key. The defaults registry is the single source of truth
 * for what the platform uses when no operator override exists (spec §3.3).
 *
 * <p>Defaults are registered at application startup and never change at runtime.
 * The registry is thread-safe.
 */
@Component
public class AdminConfigDefaultsRegistry {

    private final Map<String, Supplier<JsonNode>> defaults = new ConcurrentHashMap<>();

    /**
     * Registers a default value supplier for the given config key.
     * Subsystems call this at startup to declare their defaults.
     *
     * @param configKey the configuration key
     * @param supplier  produces the default JsonNode for this key
     */
    public void register(String configKey, Supplier<JsonNode> supplier) {
        defaults.put(configKey, supplier);
    }

    /**
     * Returns the default value for the given key, or empty if no default
     * has been registered for that key.
     */
    public Optional<JsonNode> getDefault(String configKey) {
        Supplier<JsonNode> supplier = defaults.get(configKey);
        return supplier == null ? Optional.empty() : Optional.ofNullable(supplier.get());
    }

    /**
     * Returns true if a default has been registered for the given key.
     */
    public boolean hasDefault(String configKey) {
        return defaults.containsKey(configKey);
    }
}
