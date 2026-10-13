/*
 * Copyright 2026 Aleksandr Listopad
 * SPDX-License-Identifier: Apache-2.0
 */
package ai.evacortex.nyravio.secret;

/**
 * Resolves a scheme-specific payload into a secret value.
 * Implementations must never log, cache, or expose resolved values.
 */
public interface SecretResolver {

    String scheme();

    String resolve(String payload);
}
