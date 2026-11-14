/*
 * Nyravio — Open-Source AI Workspace
 *
 * Copyright (c) 2026 Aleksandr Listopad.
 * Developed by EvaCortex Lab.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at:
 *
 *     https://www.apache.org/licenses/LICENSE-2.0
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package ai.evacortex.nyravio.admin;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

/**
 * Registry for admin configuration validators. Subsystems register validators
 * for specific config keys; all registered validators are invoked before write.
 */
@Component
public class AdminConfigValidationRegistry {

    private final Map<String, List<AdminConfigValidator>> validators =
            new ConcurrentHashMap<>();

    /**
     * Register a validator for a specific config key.
     */
    public void register(String configKey, AdminConfigValidator validator) {
        validators.computeIfAbsent(configKey, k -> new ArrayList<>()).add(validator);
    }

    /**
     * Validate a value for the given config key against all registered validators.
     * Returns the first error message found, or empty if all pass.
     */
    public Optional<String> validate(String configKey, JsonNode value) {
        List<AdminConfigValidator> list = validators.get(configKey);
        if (list == null || list.isEmpty()) {
            return Optional.empty();
        }
        for (AdminConfigValidator validator : list) {
            Optional<String> error = validator.validate(configKey, value);
            if (error.isPresent()) {
                return error;
            }
        }
        return Optional.empty();
    }

    /**
     * Check if any validators are registered for the given key.
     */
    public boolean hasValidators(String configKey) {
        List<AdminConfigValidator> list = validators.get(configKey);
        return list != null && !list.isEmpty();
    }
}
