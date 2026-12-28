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

import ai.evacortex.nyravio.admin.AdminConfigService;
import ai.evacortex.nyravio.common.AdvisoryLockService;
import ai.evacortex.nyravio.tenant.TenantContext;
import jakarta.persistence.EntityManager;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.node.IntNode;

/** Serializes read-modify-write of the entire catalogue, including the first insert. */
@Service
@Transactional
public class ProviderCatalogueEditor {
    static final String HIGH_WATER = "llm.provider.high-water";
    private final ProviderCatalogueService service;
    private final AdminConfigService config;
    private final AdvisoryLockService locks;
    private final EntityManager em;
    private final boolean allowNewLiterals;

    public boolean allowsNewLiterals() {
        return allowNewLiterals;
    }

    private void enforceSupply(ProviderConnection next, ProviderConnection old) {
        if (allowNewLiterals) return;
        boolean sameScope = old != null && old.baseUrl().equals(next.baseUrl())
                && old.providerType() == next.providerType() && old.authStrategy() == next.authStrategy();
        if ((next.credential() != null && !next.credential().isBlank()
                && (!sameScope || !next.credential().equals(old.credential())))
                || (next.customHeaders() != null && !next.customHeaders().isEmpty()
                && (!sameScope || !next.customHeaders().equals(old.customHeaders())))) {
            throw new IllegalArgumentException("New provider keys and header values are disabled by the operator");
        }
    }

    public ProviderCatalogueEditor(ProviderCatalogueService service, AdminConfigService config,
                                   AdvisoryLockService locks, EntityManager em,
                                   @org.springframework.beans.factory.annotation.Value(
                                           "${nyravio.provider-secrets.allow-new-literals:true}") boolean allowNewLiterals) {
        this.allowNewLiterals = allowNewLiterals;
        this.service = service;
        this.config = config;
        this.locks = locks;
        this.em = em;
    }

    public ProviderConnection create(ProviderConnectionRequest body, String actor) {
        var catalogue = lockCatalogue();
        int previous = highWater(catalogue);
        if (previous == Integer.MAX_VALUE) {
            throw new IllegalStateException("Provider identity space exhausted");
        }
        var connection = toConnection(body, previous + 1);
        enforceSupply(connection, null);
        catalogue.add(connection);
        config.write(HIGH_WATER, IntNode.valueOf(connection.connectionIndex()), actor);
        service.saveCatalogue(catalogue, actor);
        return connection;
    }

    public Optional<ProviderConnection> update(int index, ProviderConnectionRequest body, String actor) {
        var catalogue = lockCatalogue();
        int pos = findPositionByIndex(catalogue, index);
        if (pos < 0) return Optional.empty();

        ProviderConnection existing = catalogue.get(pos);
        // null = keep existing, "" = clear, non-empty = new value.
        // A masked hint (e.g. "****abcd") echoed back by the UI must be
        // treated as "keep existing" — never store a mask as a real credential.
        boolean managed = body.managedCredential() == null ? existing.managedCredential() : body.managedCredential();
        String credential = managed ? body.credential() : resolveCredentialUpdate(body.credential(), existing.credential());
        if (existing.managedCredential() && !managed && body.authStrategy() != AuthStrategy.NONE
                && (credential == null || credential.isBlank())) {
            throw new IllegalArgumentException("Supply a replacement credential");
        }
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
                body.timeouts(), managed, body.connectionName() == null ? existing.connectionName() : body.connectionName().strip()
        );

        enforceSupply(updated, existing);
        catalogue.set(pos, updated);
        service.saveCatalogue(catalogue, actor);
        return Optional.of(updated);
    }

    public boolean delete(int index, String actor) {
        var catalogue = lockCatalogue();
        int pos = findPositionByIndex(catalogue, index);
        if (pos < 0) return false;
        if (!em.createNativeQuery("""
                SELECT id FROM registered_models
                WHERE tenant_id = :tenant AND provider_connection_id = :binding
                """).setParameter("tenant", TenantContext.require()).setParameter("binding", Integer.toString(index))
                .setMaxResults(1).getResultList().isEmpty()) {
            throw new ai.evacortex.nyravio.error.ConflictException(
                    "Reassign all active and deleted models or disable this connection.");
        }
        // Reserve legacy IDs before removing the last durable copy of a connection.
        config.write(HIGH_WATER, IntNode.valueOf(highWater(catalogue)), actor);
        catalogue.remove(pos);
        service.saveCatalogue(catalogue, actor);
        return true;
    }

    private List<ProviderConnection> lockCatalogue() {
        locks.acquireLock("llm.provider.catalogue", TenantContext.require());
        return new ArrayList<>(service.getCatalogue());
    }

    private int highWater(List<ProviderConnection> catalogue) {
        int highest = catalogue.stream().mapToInt(ProviderConnection::connectionIndex).max().orElse(-1);
        var saved = config.read(HIGH_WATER);
        if (saved.isPresent()) {
            var value = saved.get();
            if (!value.isIntegralNumber() || !value.canConvertToInt() || value.intValue() < -1) {
                throw new IllegalStateException("Invalid provider identity counter");
            }
            return Math.max(highest, value.intValue());
        }
        // Upgrade in place. A soft-deleted model may still be restored.
        var historical = em.createNativeQuery("""
                SELECT provider_connection_id FROM registered_models WHERE tenant_id = :tenant
                UNION SELECT resource_id FROM audit_log
                WHERE tenant_id = :tenant AND resource_type = 'PROVIDER'
                """).setParameter("tenant", TenantContext.require()).getResultList();
        for (Object id : historical) {
            if (id instanceof String text) {
                try {
                    highest = Math.max(highest, Integer.parseInt(text));
                } catch (NumberFormatException ignored) {
                    // Non-numeric references cannot address a connection index.
                }
            }
        }
        return highest;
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
                body.timeouts(), Boolean.TRUE.equals(body.managedCredential()),
                body.connectionName() == null ? null : body.connectionName().strip()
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

}
