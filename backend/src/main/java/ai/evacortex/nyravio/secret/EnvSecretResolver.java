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
package ai.evacortex.nyravio.secret;

import org.springframework.stereotype.Component;

/**
 * Resolves secrets from OS environment variables.
 * Reference format: {@code env:VARIABLE_NAME}
 */
@Component
public class EnvSecretResolver implements SecretResolver {

    @Override
    public String scheme() {
        return "env";
    }

    @Override
    public String resolve(String payload) {
        if (payload == null || payload.isBlank()) {
            throw new SecretResolutionException("env: variable name is empty");
        }
        String value = System.getenv(payload);
        if (value == null || value.isBlank()) {
            throw new SecretResolutionException("Environment variable not set or blank: " + payload);
        }
        return value;
    }
}
