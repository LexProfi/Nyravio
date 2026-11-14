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

import java.util.Optional;
import tools.jackson.databind.JsonNode;

/**
 * Functional interface for validating admin configuration values before persist.
 * Implementations return an error message if validation fails, or empty if valid.
 */
@FunctionalInterface
public interface AdminConfigValidator {

    /**
     * Validate the given value for a config key.
     *
     * @param key   the configuration key
     * @param value the incoming JSON value
     * @return an error message if invalid, or empty if valid
     */
    Optional<String> validate(String key, JsonNode value);
}
