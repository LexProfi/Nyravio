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

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ai.evacortex.nyravio.admin.AdminConfigEntry;
import ai.evacortex.nyravio.admin.AdminConfigRepository;
import ai.evacortex.nyravio.identity.UserRepository;
import ai.evacortex.nyravio.tenant.TenantProperties;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.core.env.Environment;

@ExtendWith(OutputCaptureExtension.class)
class StartupReporterTest {

    private final AdminConfigRepository adminConfigRepository = mock(AdminConfigRepository.class);
    private final UserRepository userRepository = mock(UserRepository.class);
    private final Environment environment = mock(Environment.class);

    @Test
    void reportsAllServicesConfigured(CapturedOutput output) {
        var serviceUrls = new ExternalServiceUrlProperties(
                "http://retrieval:8080", "http://encoder:8080",
                "http://extractor:8080", "http://embedding:8080",
                "http://provider:8080", false);
        var tenantProps = new TenantProperties(false, "default");
        var reporter = new StartupReporter(serviceUrls, tenantProps,
                adminConfigRepository, userRepository, environment);
        when(environment.getActiveProfiles()).thenReturn(new String[]{});

        reporter.report();

        assertThat(output.getOut())
                .contains("External service 'retrieval' configured")
                .contains("External service 'encoder' configured")
                .contains("External service 'extractor' configured")
                .contains("External service 'embedding' configured")
                .contains("External service 'default-provider' configured")
                .doesNotContain("not configured");
    }

    @Test
    void reportsMissingOptionalServices(CapturedOutput output) {
        var serviceUrls = new ExternalServiceUrlProperties(null, null, null, null, null, false);
        var tenantProps = new TenantProperties(false, "default");
        var reporter = new StartupReporter(serviceUrls, tenantProps,
                adminConfigRepository, userRepository, environment);
        when(environment.getActiveProfiles()).thenReturn(new String[]{});

        reporter.report();

        assertThat(output.getOut())
                .contains("External service 'retrieval' not configured")
                .contains("External service 'encoder' not configured")
                .contains("External service 'extractor' not configured")
                .contains("External service 'default-provider' not configured");
    }

    @Test
    void warnsDevTenantInProduction(CapturedOutput output) {
        var serviceUrls = new ExternalServiceUrlProperties(null, null, null, null, null, false);
        var tenantProps = new TenantProperties(true, "default");
        var reporter = new StartupReporter(serviceUrls, tenantProps,
                adminConfigRepository, userRepository, environment);
        when(environment.getActiveProfiles()).thenReturn(new String[]{"prod"});
        when(adminConfigRepository.findByTenantIdAndConfigKey("default", "setup.completed"))
                .thenReturn(Optional.of(new AdminConfigEntry("default", "setup.completed")));

        reporter.report();

        assertThat(output.getOut())
                .contains("Single-tenant mode is enabled in a production profile");
    }

    @Test
    void noWarningDevTenantInDev(CapturedOutput output) {
        var serviceUrls = new ExternalServiceUrlProperties(null, null, null, null, null, false);
        var tenantProps = new TenantProperties(true, "default");
        var reporter = new StartupReporter(serviceUrls, tenantProps,
                adminConfigRepository, userRepository, environment);
        when(environment.getActiveProfiles()).thenReturn(new String[]{"dev"});
        when(adminConfigRepository.findByTenantIdAndConfigKey("default", "setup.completed"))
                .thenReturn(Optional.of(new AdminConfigEntry("default", "setup.completed")));

        reporter.report();

        assertThat(output.getOut())
                .doesNotContain("Single-tenant mode is enabled in a production profile");
    }

    @Test
    void detectsSetupMode(CapturedOutput output) {
        var serviceUrls = new ExternalServiceUrlProperties(null, null, null, null, null, false);
        var tenantProps = new TenantProperties(true, "default");
        var reporter = new StartupReporter(serviceUrls, tenantProps,
                adminConfigRepository, userRepository, environment);
        when(environment.getActiveProfiles()).thenReturn(new String[]{});
        when(environment.getProperty("server.port", "8080")).thenReturn("8080");
        when(adminConfigRepository.findByTenantIdAndConfigKey("default", "setup.completed"))
                .thenReturn(Optional.empty());
        when(userRepository.existsByTenantId("default")).thenReturn(false);

        reporter.report();

        assertThat(output.getOut())
                .contains("Setup mode active")
                .contains("http://localhost:8080/api/setup");
    }

    @Test
    void skipsSetupModeWhenUsersExist(CapturedOutput output) {
        var serviceUrls = new ExternalServiceUrlProperties(null, null, null, null, null, false);
        var tenantProps = new TenantProperties(true, "default");
        var reporter = new StartupReporter(serviceUrls, tenantProps,
                adminConfigRepository, userRepository, environment);
        when(environment.getActiveProfiles()).thenReturn(new String[]{});
        when(adminConfigRepository.findByTenantIdAndConfigKey("default", "setup.completed"))
                .thenReturn(Optional.empty());
        when(userRepository.existsByTenantId("default")).thenReturn(true);

        reporter.report();

        assertThat(output.getOut())
                .doesNotContain("Setup mode active");
    }

    @Test
    void skipsSetupModeWhenFlagExists(CapturedOutput output) {
        var serviceUrls = new ExternalServiceUrlProperties(null, null, null, null, null, false);
        var tenantProps = new TenantProperties(true, "default");
        var reporter = new StartupReporter(serviceUrls, tenantProps,
                adminConfigRepository, userRepository, environment);
        when(environment.getActiveProfiles()).thenReturn(new String[]{});
        when(adminConfigRepository.findByTenantIdAndConfigKey("default", "setup.completed"))
                .thenReturn(Optional.of(new AdminConfigEntry("default", "setup.completed")));

        reporter.report();

        assertThat(output.getOut())
                .doesNotContain("Setup mode active");
    }
}
