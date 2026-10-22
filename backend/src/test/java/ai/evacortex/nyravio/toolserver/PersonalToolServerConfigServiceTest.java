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
package ai.evacortex.nyravio.toolserver;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ai.evacortex.nyravio.admin.AdminConfigService;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

class PersonalToolServerConfigServiceTest {

    private final AdminConfigService adminConfig =
            mock(AdminConfigService.class);
    private final ObjectMapper mapper = new ObjectMapper();

    @Test
    void singleTenantDefaultsEnabled() {
        var service = new PersonalToolServerConfigService(
                adminConfig, "single-tenant");
        when(adminConfig.read("personal-tool-servers"))
                .thenReturn(Optional.empty());

        assertThat(service.isEnabled()).isTrue();
    }

    @Test
    void multiTenantDefaultsDisabled() {
        var service = new PersonalToolServerConfigService(
                adminConfig, "multi-tenant");
        when(adminConfig.read("personal-tool-servers"))
                .thenReturn(Optional.empty());

        assertThat(service.isEnabled()).isFalse();
    }

    @Test
    void singleTenantDefaultsBlanketApprovalFalse() {
        var service = new PersonalToolServerConfigService(
                adminConfig, "single-tenant");
        when(adminConfig.read("personal-tool-servers"))
                .thenReturn(Optional.empty());

        assertThat(service.isBlanketApprovalRequired()).isFalse();
    }

    @Test
    void multiTenantDefaultsBlanketApprovalTrue() {
        var service = new PersonalToolServerConfigService(
                adminConfig, "multi-tenant");
        when(adminConfig.read("personal-tool-servers"))
                .thenReturn(Optional.empty());

        assertThat(service.isBlanketApprovalRequired()).isTrue();
    }

    @Test
    void explicitConfigOverridesDefaults() {
        var service = new PersonalToolServerConfigService(
                adminConfig, "single-tenant");
        ObjectNode config = mapper.createObjectNode();
        config.put("enabled", false);
        config.put("maxServersPerUser", 5);
        config.put("blanketApprovalRequired", true);
        when(adminConfig.read("personal-tool-servers"))
                .thenReturn(Optional.of(config));

        assertThat(service.isEnabled()).isFalse();
        assertThat(service.getMaxServersPerUser()).isEqualTo(5);
        assertThat(service.isBlanketApprovalRequired()).isTrue();
    }

    @Test
    void defaultMaxServersIsTen() {
        var service = new PersonalToolServerConfigService(
                adminConfig, "single-tenant");
        when(adminConfig.read("personal-tool-servers"))
                .thenReturn(Optional.empty());

        assertThat(service.getMaxServersPerUser()).isEqualTo(10);
    }

    @Test
    void trustLevelsEnabledByDefault() {
        var service = new PersonalToolServerConfigService(
                adminConfig, "single-tenant");
        when(adminConfig.read("personal-tool-servers"))
                .thenReturn(Optional.empty());

        assertThat(service.isTrustLevelsEnabled()).isTrue();
    }

    @Test
    void adminAuditDisabledByDefault() {
        var service = new PersonalToolServerConfigService(
                adminConfig, "single-tenant");
        when(adminConfig.read("personal-tool-servers"))
                .thenReturn(Optional.empty());

        assertThat(service.isAdminAuditVisible()).isFalse();
    }

    @Test
    void complianceVisibleDisabledByDefault() {
        var service = new PersonalToolServerConfigService(
                adminConfig, "single-tenant");
        when(adminConfig.read("personal-tool-servers"))
                .thenReturn(Optional.empty());

        assertThat(service.isComplianceVisible()).isFalse();
    }

    @Test
    void nullDeploymentModeDefaultsSingleTenant() {
        var service = new PersonalToolServerConfigService(
                adminConfig, null);
        when(adminConfig.read("personal-tool-servers"))
                .thenReturn(Optional.empty());

        assertThat(service.isEnabled()).isTrue();
        assertThat(service.isBlanketApprovalRequired()).isFalse();
    }
}
