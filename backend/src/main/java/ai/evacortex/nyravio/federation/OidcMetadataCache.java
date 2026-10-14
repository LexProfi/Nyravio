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
package ai.evacortex.nyravio.federation;

import com.nimbusds.jose.jwk.JWKSet;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@Component
public class OidcMetadataCache {

    private static final Logger log = LoggerFactory.getLogger(OidcMetadataCache.class);
    private static final Duration DISCOVERY_TTL = Duration.ofHours(1);
    private static final Duration JWKS_TTL = Duration.ofMinutes(15);
    private static final String WELL_KNOWN_SUFFIX = "/.well-known/openid-configuration";

    private final RestClient restClient;
    private final ObjectMapper objectMapper;
    private final Map<String, CachedEntry<OidcDiscovery>> discoveryCache = new ConcurrentHashMap<>();
    private final Map<String, CachedEntry<JWKSet>> jwksCache = new ConcurrentHashMap<>();

    public OidcMetadataCache(ObjectMapper objectMapper) {
        this.restClient = RestClient.create();
        this.objectMapper = objectMapper;
    }

    public OidcDiscovery getDiscovery(String issuerUrl) {
        CachedEntry<OidcDiscovery> cached = discoveryCache.get(issuerUrl);
        if (cached != null && !cached.isExpired()) {
            return cached.value();
        }

        String discoveryUrl = issuerUrl.endsWith("/")
                ? issuerUrl.substring(0, issuerUrl.length() - 1) + WELL_KNOWN_SUFFIX
                : issuerUrl + WELL_KNOWN_SUFFIX;

        String body = restClient.get()
                .uri(discoveryUrl)
                .retrieve()
                .body(String.class);

        try {
            JsonNode json = objectMapper.readTree(body);
            OidcDiscovery discovery = new OidcDiscovery(
                    json.path("authorization_endpoint").asString(),
                    json.path("token_endpoint").asString(),
                    json.path("jwks_uri").asString(),
                    json.path("issuer").asString()
            );
            discoveryCache.put(issuerUrl, new CachedEntry<>(discovery, Instant.now().plus(DISCOVERY_TTL)));
            log.debug("OIDC discovery cached (issuer={})", issuerUrl);
            return discovery;
        } catch (Exception e) {
            throw new SsoAuthenticationException("Failed to parse OIDC discovery document");
        }
    }

    public JWKSet getJwks(String jwksUri) {
        CachedEntry<JWKSet> cached = jwksCache.get(jwksUri);
        if (cached != null && !cached.isExpired()) {
            return cached.value();
        }

        String body = restClient.get()
                .uri(jwksUri)
                .retrieve()
                .body(String.class);

        try {
            JWKSet jwkSet = JWKSet.parse(body);
            jwksCache.put(jwksUri, new CachedEntry<>(jwkSet, Instant.now().plus(JWKS_TTL)));
            log.debug("JWKS cached (uri={})", jwksUri);
            return jwkSet;
        } catch (Exception e) {
            throw new SsoAuthenticationException("Failed to parse JWKS");
        }
    }

    public record OidcDiscovery(
            String authorizationEndpoint,
            String tokenEndpoint,
            String jwksUri,
            String issuer
    ) {}

    private record CachedEntry<T>(T value, Instant expiresAt) {
        boolean isExpired() {
            return Instant.now().isAfter(expiresAt);
        }
    }
}
