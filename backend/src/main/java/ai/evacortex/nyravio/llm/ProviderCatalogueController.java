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
package ai.evacortex.nyravio.llm;

import ai.evacortex.nyravio.audit.AuditAction;
import ai.evacortex.nyravio.audit.AuditEntry;
import ai.evacortex.nyravio.audit.AuditResourceType;
import ai.evacortex.nyravio.audit.AuditService;
import ai.evacortex.nyravio.identity.TokenClaims;
import ai.evacortex.nyravio.net.OutboundEndpointValidator;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.OptionalInt;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.authentication.InsufficientAuthenticationException;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * REST API for managing the tenant-scoped LLM provider catalogue.
 *
 * <p>The catalogue is stored as a JSON array in the admin configuration
 * store. Each connection has a stable {@code connectionIndex} used as
 * the REST identifier. Credentials are redacted in all responses.
 */
@RestController
@RequestMapping("/api/admin/llm-providers")
@PreAuthorize("hasRole('ADMIN') or hasRole('SYSTEM_ADMIN')")
public class ProviderCatalogueController {

    private static final Logger log = LoggerFactory.getLogger(
            ProviderCatalogueController.class);
    private static final Duration TEST_TIMEOUT = Duration.ofSeconds(10);

    private final ProviderCatalogueService catalogueService;
    private final ProviderAuthenticator authenticator;
    private final AuditService auditService;
    private final OutboundEndpointValidator endpointValidator;

    public ProviderCatalogueController(ProviderCatalogueService catalogueService,
                                       ProviderAuthenticator authenticator,
                                       AuditService auditService,
                                       OutboundEndpointValidator endpointValidator) {
        this.catalogueService = catalogueService;
        this.authenticator = authenticator;
        this.auditService = auditService;
        this.endpointValidator = endpointValidator;
    }

    @GetMapping
    public ResponseEntity<List<ProviderConnectionResponse>> listAll(HttpServletRequest request) {
        requireClaims(request);
        List<ProviderConnectionResponse> responses = catalogueService.getCatalogue().stream()
                .map(ProviderConnectionResponse::from)
                .toList();
        return ResponseEntity.ok(responses);
    }

    @GetMapping("/{index}")
    public ResponseEntity<ProviderConnectionResponse> getByIndex(
            @PathVariable int index,
            HttpServletRequest request) {
        requireClaims(request);
        return findByIndex(index)
                .map(conn -> ResponseEntity.ok(ProviderConnectionResponse.from(conn)))
                .orElseGet(() -> ResponseEntity.notFound().build());
    }

    @PostMapping
    public ResponseEntity<ProviderConnectionResponse> create(
            @Valid @RequestBody ProviderConnectionRequest body,
            HttpServletRequest request) {
        TokenClaims claims = requireClaims(request);

        List<ProviderConnection> catalogue = new ArrayList<>(catalogueService.getCatalogue());
        int nextIndex = catalogue.stream()
                .mapToInt(ProviderConnection::connectionIndex)
                .max()
                .orElse(-1) + 1;

        ProviderConnection newConn = toConnection(body, nextIndex);
        catalogue.add(newConn);
        catalogueService.saveCatalogue(catalogue, claims.subject());

        auditService.record(AuditEntry.builder(claims.tenantId(), AuditAction.CREATED,
                        AuditResourceType.PROVIDER)
                .actorId(claims.subject())
                .resourceId(String.valueOf(nextIndex))
                .sourceAddress(request.getRemoteAddr())
                .build());

        return ResponseEntity.status(HttpStatus.CREATED)
                .body(ProviderConnectionResponse.from(newConn));
    }

    @PutMapping("/{index}")
    public ResponseEntity<ProviderConnectionResponse> update(
            @PathVariable int index,
            @Valid @RequestBody ProviderConnectionRequest body,
            HttpServletRequest request) {
        TokenClaims claims = requireClaims(request);

        List<ProviderConnection> catalogue = new ArrayList<>(catalogueService.getCatalogue());
        int pos = findPositionByIndex(catalogue, index);
        if (pos < 0) {
            return ResponseEntity.notFound().build();
        }

        ProviderConnection existing = catalogue.get(pos);
        // null = keep existing, "" = clear, non-empty = new value.
        // A masked hint (e.g. "****abcd") echoed back by the UI must be
        // treated as "keep existing" — never store a mask as a real credential.
        String credential = resolveCredentialUpdate(body.credential(), existing.credential());
        // null = keep existing, non-null (including empty map) = full replacement.
        // Same mask rule applies to header values.
        Map<String, String> customHeaders = resolveHeadersUpdate(
                body.customHeaders(), existing.customHeaders());

        ProviderConnection updated = new ProviderConnection(
                body.providerType(),
                index,
                body.baseUrl(),
                credential,
                body.authStrategy(),
                body.enabled(),
                body.allowedModels(),
                body.tags(),
                customHeaders,
                body.timeouts()
        );

        catalogue.set(pos, updated);
        catalogueService.saveCatalogue(catalogue, claims.subject());

        auditService.record(AuditEntry.builder(claims.tenantId(), AuditAction.UPDATED,
                        AuditResourceType.PROVIDER)
                .actorId(claims.subject())
                .resourceId(String.valueOf(index))
                .sourceAddress(request.getRemoteAddr())
                .build());

        return ResponseEntity.ok(ProviderConnectionResponse.from(updated));
    }

    @DeleteMapping("/{index}")
    public ResponseEntity<Void> delete(
            @PathVariable int index,
            HttpServletRequest request) {
        TokenClaims claims = requireClaims(request);

        List<ProviderConnection> catalogue = new ArrayList<>(catalogueService.getCatalogue());
        int pos = findPositionByIndex(catalogue, index);
        if (pos < 0) {
            return ResponseEntity.notFound().build();
        }

        catalogue.remove(pos);
        catalogueService.saveCatalogue(catalogue, claims.subject());

        auditService.record(AuditEntry.builder(claims.tenantId(), AuditAction.DELETED,
                        AuditResourceType.PROVIDER)
                .actorId(claims.subject())
                .resourceId(String.valueOf(index))
                .sourceAddress(request.getRemoteAddr())
                .build());

        return ResponseEntity.noContent().build();
    }

    @PostMapping("/{index}/test")
    public ResponseEntity<ConnectionTestResponse> testConnection(
            @PathVariable int index,
            HttpServletRequest request) {
        TokenClaims claims = requireClaims(request);
        return findByIndex(index)
                .map(conn -> ResponseEntity.ok(executeConnectionTest(conn, claims)))
                .orElseGet(() -> ResponseEntity.notFound().build());
    }

    private ConnectionTestResponse executeConnectionTest(ProviderConnection conn,
                                                          TokenClaims claims) {
        long start = System.currentTimeMillis();
        try {
            boolean allowPrivate =
                    conn.providerType() == ProviderType.LOCAL;
            endpointValidator.validate(conn.baseUrl(), allowPrivate);

            HttpRequest.Builder builder = HttpRequest.newBuilder()
                    .uri(URI.create(conn.baseUrl()))
                    .timeout(TEST_TIMEOUT)
                    .GET();

            authenticator.apply(builder, conn, claims.tenantId(), "connection-test");

            HttpResponse<Void> response;
            try (HttpClient client = HttpClient.newBuilder()
                    .connectTimeout(TEST_TIMEOUT)
                    .followRedirects(HttpClient.Redirect.NEVER)
                    .build()) {
                response = client.send(builder.build(),
                        HttpResponse.BodyHandlers.discarding());
            }

            long elapsed = System.currentTimeMillis() - start;
            return ConnectionTestResponse.success(response.statusCode(), elapsed);
        } catch (Exception e) {
            long elapsed = System.currentTimeMillis() - start;
            log.warn("Connection test failed for provider index {}",
                    conn.connectionIndex(), e);
            return ConnectionTestResponse.failure("Connection test failed", elapsed);
        }
    }

    private java.util.Optional<ProviderConnection> findByIndex(int index) {
        return catalogueService.getCatalogue().stream()
                .filter(c -> c.connectionIndex() == index)
                .findFirst();
    }

    private static int findPositionByIndex(List<ProviderConnection> catalogue, int index) {
        for (int i = 0; i < catalogue.size(); i++) {
            if (catalogue.get(i).connectionIndex() == index) {
                return i;
            }
        }
        return -1;
    }

    private static ProviderConnection toConnection(ProviderConnectionRequest body, int index) {
        return new ProviderConnection(
                body.providerType(),
                index,
                body.baseUrl(),
                body.credential(),
                body.authStrategy(),
                body.enabled(),
                body.allowedModels(),
                body.tags(),
                body.customHeaders(),
                body.timeouts()
        );
    }

    private static final String MASK_PREFIX = "****";

    /**
     * Determines the credential to persist on update.
     * {@code null} → keep existing, {@code ""} → clear,
     * masked hint (starts with "****") → keep existing,
     * anything else → new real value.
     */
    private static String resolveCredentialUpdate(String submitted, String existing) {
        if (submitted == null) {
            return existing;
        }
        if (submitted.startsWith(MASK_PREFIX)) {
            return existing;
        }
        return submitted;
    }

    /**
     * Applies the same mask-aware rule to custom header values.
     * A {@code null} map means "keep existing headers".
     */
    private static Map<String, String> resolveHeadersUpdate(
            Map<String, String> submitted, Map<String, String> existing) {
        if (submitted == null) {
            return existing;
        }
        if (existing == null || existing.isEmpty()) {
            return submitted;
        }
        Map<String, String> resolved = new java.util.LinkedHashMap<>(submitted);
        resolved.replaceAll((key, value) -> {
            if (value != null && value.startsWith(MASK_PREFIX)) {
                return existing.getOrDefault(key, value);
            }
            return value;
        });
        return resolved;
    }

    private static TokenClaims requireClaims(HttpServletRequest request) {
        TokenClaims claims = (TokenClaims) request.getAttribute("tokenClaims");
        if (claims == null) {
            throw new InsufficientAuthenticationException("Authentication required");
        }
        return claims;
    }
}
