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

import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * Dispatches secret references of the form {@code scheme:payload} to the
 * appropriate {@link SecretResolver}. Fail-closed: unknown schemes, malformed
 * references, and empty resolved values all throw.
 */
@Service
public class SecretResolutionService {

    private static final Logger log = LoggerFactory.getLogger(SecretResolutionService.class);

    private final Map<String, SecretResolver> resolvers;
    private final SecretProperties properties;

    public SecretResolutionService(List<SecretResolver> resolverList, SecretProperties properties) {
        this.resolvers = resolverList.stream()
                .collect(Collectors.toMap(SecretResolver::scheme, Function.identity()));
        this.properties = properties;
    }

    /**
     * Resolves a secret reference. The reference format is {@code scheme:payload},
     * where everything after the first colon is the scheme-specific payload.
     *
     * @throws SecretResolutionException if the reference is malformed, the scheme
     *         is unknown, the scheme is blocked, or the resolved value is empty
     */
    public String resolve(String reference) {
        if (reference == null || reference.isBlank()) {
            throw new SecretResolutionException("Secret reference is null or blank");
        }

        int colonIndex = reference.indexOf(':');
        if (colonIndex <= 0) {
            throw new SecretResolutionException("Malformed secret reference — expected scheme:payload");
        }

        String scheme = reference.substring(0, colonIndex);
        String payload = reference.substring(colonIndex + 1);

        if ("plain".equals(scheme) && !properties.plainAllowed()) {
            throw new SecretResolutionException("plain: scheme is blocked in the current profile");
        }

        SecretResolver resolver = resolvers.get(scheme);
        if (resolver == null) {
            throw new SecretResolutionException("Unknown secret scheme: " + scheme);
        }

        log.debug("Resolving secret with scheme: {}", scheme);
        String value = resolver.resolve(payload);
        if (value == null || value.isBlank()) {
            throw new SecretResolutionException("Resolved value is empty for scheme: " + scheme);
        }
        return value;
    }
}
