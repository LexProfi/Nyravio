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
package ai.evacortex.nyravio.startup;

import ai.evacortex.nyravio.admin.AdminConfigRepository;
import ai.evacortex.nyravio.identity.UserRepository;
import ai.evacortex.nyravio.tenant.TenantProperties;
import java.util.Arrays;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.core.annotation.Order;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

@Component
public class StartupReporter {

    private static final Logger log = LoggerFactory.getLogger(StartupReporter.class);
    private static final String SETUP_COMPLETED_KEY = "setup.completed";

    private final ExternalServiceUrlProperties serviceUrls;
    private final TenantProperties tenantProperties;
    private final AdminConfigRepository adminConfigRepository;
    private final UserRepository userRepository;
    private final Environment environment;

    public StartupReporter(ExternalServiceUrlProperties serviceUrls,
                           TenantProperties tenantProperties,
                           AdminConfigRepository adminConfigRepository,
                           UserRepository userRepository,
                           Environment environment) {
        this.serviceUrls = serviceUrls;
        this.tenantProperties = tenantProperties;
        this.adminConfigRepository = adminConfigRepository;
        this.userRepository = userRepository;
        this.environment = environment;
    }

    @EventListener(ApplicationReadyEvent.class)
    @Order(2)
    public void report() {
        reportServiceUrls();
        checkDevModeInProduction();
        detectSetupMode();
    }

    private void reportServiceUrls() {
        reportServiceUrl("retrieval", serviceUrls.retrievalUrl(), "RAG orchestration");
        reportServiceUrl("encoder", serviceUrls.encoderUrl(), "semantic indexing");
        reportServiceUrl("extractor", serviceUrls.extractorUrl(), "document extraction");
        reportServiceUrl("embedding", serviceUrls.embeddingUrl(), "vector embedding");
        reportServiceUrl("default-provider", serviceUrls.defaultProviderUrl(), "LLM provider");
    }

    private void reportServiceUrl(String name, String url, String feature) {
        if (url != null && !url.isBlank()) {
            log.info("External service '{}' configured", name);
        } else {
            log.warn("External service '{}' not configured — {} disabled", name, feature);
        }
    }

    private void checkDevModeInProduction() {
        if (!tenantProperties.singleTenant()) {
            return;
        }
        String[] profiles = environment.getActiveProfiles();
        boolean isProduction = Arrays.stream(profiles)
                .anyMatch(p -> "prod".equalsIgnoreCase(p) || "production".equalsIgnoreCase(p));
        if (isProduction) {
            throw new IllegalStateException(
                    "Single-tenant mode is enabled in a production profile. "
                    + "This mode disables tenant isolation and is intended for "
                    + "development only. Disable single-tenant mode or remove "
                    + "the production profile to start the application.");
        }
    }

    private void detectSetupMode() {
        if (!tenantProperties.singleTenant()) {
            return;
        }
        String tenantId = tenantProperties.defaultId();
        boolean setupCompleted = adminConfigRepository
                .findByTenantIdAndConfigKey(tenantId, SETUP_COMPLETED_KEY)
                .isPresent();
        if (setupCompleted) {
            return;
        }
        boolean hasUsers = userRepository.existsByTenantId(tenantId);
        if (!hasUsers) {
            String port = environment.getProperty("server.port", "8080");
            log.info("Setup mode active — complete first-user setup at http://localhost:{}/api/setup",
                    port);
        }
    }
}
