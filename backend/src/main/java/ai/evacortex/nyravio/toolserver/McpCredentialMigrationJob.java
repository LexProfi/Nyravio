/*
 * Nyravio — Open-Source AI Workspace
 * Copyright (c) 2026 Aleksandr Listopad. Developed by EvaCortex Lab.
 * SPDX-License-Identifier: Apache-2.0
 */
package ai.evacortex.nyravio.toolserver;

import ai.evacortex.nyravio.admin.AdminConfigService;
import ai.evacortex.nyravio.tenant.Tenant;
import ai.evacortex.nyravio.tenant.TenantContext;
import ai.evacortex.nyravio.tenant.TenantRepository;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

/**
 * Fail-closed upgrade gate: plaintext legacy secrets must not remain in an
 * existing installation simply because a catalogue is never opened in UI.
 * Runs after tenant bootstrap and before the instance reports readiness.
 */
@Component
public class McpCredentialMigrationJob {
    private final McpCredentialCipher cipher;
    private final TenantRepository tenants;
    private final PersonalToolServerRepository personal;
    private final PersonalToolServerService personalService;
    private final AdminConfigService config;
    private final ToolServerCatalogueService catalogue;

    public McpCredentialMigrationJob(
            McpCredentialCipher cipher,
            TenantRepository tenants,
            PersonalToolServerRepository personal,
            PersonalToolServerService personalService,
            AdminConfigService config,
            ToolServerCatalogueService catalogue) {
        this.cipher = cipher;
        this.tenants = tenants;
        this.personal = personal;
        this.personalService = personalService;
        this.config = config;
        this.catalogue = catalogue;
    }

    @EventListener(ApplicationReadyEvent.class)
    @Order(2)
    public void migrateOnStartup() {
        if (!cipher.configured()) {
            boolean personalSecrets = false;
            boolean sharedSecrets = false;
            String previous = TenantContext.get();
            try {
                for (Tenant tenant : tenants.findAll()) {
                    TenantContext.set(tenant.getId());
                    if (!personalSecrets) {
                        personalSecrets = personal.findAll().stream()
                                .anyMatch(server -> server.getAuthCredential() != null
                                        && !server.getAuthCredential().isBlank());
                    }
                    JsonNode node = config.read(ToolServerCatalogueService.CONFIG_KEY)
                            .orElse(null);
                    if (node != null && node.isArray()) {
                        for (JsonNode connection : node) {
                            JsonNode secret = connection.path("auth").path("credential");
                            if (secret.isString() && !secret.asString().isBlank()) {
                                sharedSecrets = true;
                                break;
                            }
                        }
                    }
                    if (personalSecrets && sharedSecrets) break;
                }
            } finally {
                if (previous == null) TenantContext.clear();
                else TenantContext.set(previous);
            }
            if (personalSecrets || sharedSecrets) {
                throw new IllegalStateException(
                        "MCP credentials found without NYRAVIO_MCP_MASTER_KEYS; "
                        + "startup blocked until an encryption key is configured");
            }
            return;
        }

        // The transactional personal service updates old rows atomically. A
        // malformed encrypted row fails boot rather than leaking plaintext.
        String previous = TenantContext.get();
        try {
            for (Tenant tenant : tenants.findAll()) {
                TenantContext.set(tenant.getId());
                personalService.rotateStoredCredentials();
                // A transactional read also encrypts legacy shared JSON and
                // rotates old key versions via AdminConfigService.
                catalogue.getCatalogue();
            }
        } finally {
            if (previous == null) TenantContext.clear();
            else TenantContext.set(previous);
        }
    }
}
