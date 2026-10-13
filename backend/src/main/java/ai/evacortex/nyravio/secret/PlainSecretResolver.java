/*
 * Copyright 2026 Aleksandr Listopad
 * SPDX-License-Identifier: Apache-2.0
 */
package ai.evacortex.nyravio.secret;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Returns the literal payload as the secret value.
 * Emits a warning on every call. Intended for local development only;
 * can be blocked in production via configuration.
 */
@Component
public class PlainSecretResolver implements SecretResolver {

    private static final Logger log = LoggerFactory.getLogger(PlainSecretResolver.class);

    @Override
    public String scheme() {
        return "plain";
    }

    @Override
    public String resolve(String payload) {
        log.warn("Resolving secret using plain: scheme — this is insecure and should not be used in production");
        if (payload == null || payload.isEmpty()) {
            throw new SecretResolutionException("plain: value is empty");
        }
        return payload;
    }
}
