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

import ai.evacortex.nyravio.net.BoundedBodyHandler;
import ai.evacortex.nyravio.net.OutboundEndpointValidator;
import com.nimbusds.jose.jwk.JWKSet;
import java.io.InputStream;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@Component
public class OidcMetadataCache {

    private static final Logger log = LoggerFactory.getLogger(OidcMetadataCache.class);
    private static final Duration DISCOVERY_TTL = Duration.ofHours(1);
    private static final Duration JWKS_TTL = Duration.ofMinutes(15);
    private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(10);
    private static final Duration READ_TIMEOUT = Duration.ofSeconds(15);
    private static final String WELL_KNOWN_SUFFIX = "/.well-known/openid-configuration";
    private static final int MAX_CACHE_ENTRIES = 50;

    private final RestClient restClient;
    private final ObjectMapper objectMapper;
    private final OutboundEndpointValidator endpointValidator;
    private final Map<String, CachedEntry<OidcDiscovery>> discoveryCache = new ConcurrentHashMap<>();
    private final Map<String, CachedEntry<JWKSet>> jwksCache = new ConcurrentHashMap<>();

    public OidcMetadataCache(ObjectMapper objectMapper,
                              OutboundEndpointValidator endpointValidator) {
        HttpClient httpClient = HttpClient.newBuilder()
                .followRedirects(HttpClient.Redirect.NEVER)
                .connectTimeout(CONNECT_TIMEOUT)
                .build();
        JdkClientHttpRequestFactory requestFactory = new JdkClientHttpRequestFactory(httpClient);
        requestFactory.setReadTimeout(READ_TIMEOUT);
        this.restClient = RestClient.builder().requestFactory(requestFactory).build();
        this.objectMapper = objectMapper;
        this.endpointValidator = endpointValidator;
    }

    public OidcDiscovery getDiscovery(String issuerUrl) {
        CachedEntry<OidcDiscovery> cached = discoveryCache.get(issuerUrl);
        if (cached != null && !cached.isExpired()) {
            return cached.value();
        }

        endpointValidator.validate(issuerUrl);

        String discoveryUrl = issuerUrl.endsWith("/")
                ? issuerUrl.substring(0, issuerUrl.length() - 1) + WELL_KNOWN_SUFFIX
                : issuerUrl + WELL_KNOWN_SUFFIX;

        try (InputStream is = restClient.get()
                .uri(discoveryUrl)
                .retrieve()
                .body(InputStream.class)) {
            String body = is == null ? null
                    : new String(BoundedBodyHandler.bounded(is, 524_288)
                            .readAllBytes(), StandardCharsets.UTF_8);
            JsonNode json = objectMapper.readTree(body);
            String authEndpoint = json.path("authorization_endpoint").asString();
            String tokenEndpoint = json.path("token_endpoint").asString();
            String jwksUriValue = json.path("jwks_uri").asString();
            String issuerValue = json.path("issuer").asString();
            if (authEndpoint == null || authEndpoint.isBlank()
                    || tokenEndpoint == null || tokenEndpoint.isBlank()
                    || jwksUriValue == null || jwksUriValue.isBlank()
                    || issuerValue == null || issuerValue.isBlank()) {
                throw new SsoAuthenticationException(
                        "OIDC discovery document missing required fields");
            }
            requireHttpsUrl(authEndpoint, "authorization_endpoint");
            requireHttpsUrl(tokenEndpoint, "token_endpoint");
            requireHttpsUrl(jwksUriValue, "jwks_uri");
            OidcDiscovery discovery = new OidcDiscovery(
                    authEndpoint, tokenEndpoint, jwksUriValue, issuerValue);
            evictExpired(discoveryCache);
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

        // The jwksUri comes from the OIDC discovery document, which could be
        // attacker-controlled. Validate against SSRF before fetching.
        endpointValidator.validate(jwksUri);

        try (InputStream jwksIs = restClient.get()
                .uri(jwksUri)
                .retrieve()
                .body(InputStream.class)) {
            String jwksBody = jwksIs == null ? null
                    : new String(BoundedBodyHandler.bounded(jwksIs, 524_288)
                            .readAllBytes(), StandardCharsets.UTF_8);
            JWKSet jwkSet = JWKSet.parse(jwksBody);
            evictExpired(jwksCache);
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

    private static <T> void evictExpired(Map<String, CachedEntry<T>> cache) {
        if (cache.size() > MAX_CACHE_ENTRIES) {
            cache.entrySet().removeIf(e -> e.getValue().isExpired());
        }
    }

    private static void requireHttpsUrl(String url, String fieldName) {
        if (!url.startsWith("https://")) {
            throw new SsoAuthenticationException(
                    "OIDC discovery " + fieldName + " must use HTTPS scheme");
        }
    }

    private record CachedEntry<T>(T value, Instant expiresAt) {
        boolean isExpired() {
            return Instant.now().isAfter(expiresAt);
        }
    }
}
