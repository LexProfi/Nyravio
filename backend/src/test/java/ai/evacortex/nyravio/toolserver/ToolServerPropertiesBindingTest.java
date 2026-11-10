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

import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;

class ToolServerPropertiesBindingTest {

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withUserConfiguration(PropertiesConfiguration.class);

    @Test
    void bindsCanonicalConstructorWithAllToolServerSettings() {
        contextRunner.withPropertyValues(
                "nyravio.tool-server.max-servers-per-tenant=17",
                "nyravio.tool-server.init-timeout-seconds=18",
                "nyravio.tool-server.call-timeout-seconds=19",
                "nyravio.tool-server.discovery-timeout-seconds=20",
                "nyravio.tool-server.connect-timeout-seconds=21",
                "nyravio.tool-server.allow-private-networks=false")
                .run(context -> {
                    assertThat(context).hasSingleBean(ToolServerProperties.class);
                    ToolServerProperties properties = context.getBean(ToolServerProperties.class);
                    assertThat(properties.maxServersPerTenant()).isEqualTo(17);
                    assertThat(properties.initTimeoutSeconds()).isEqualTo(18);
                    assertThat(properties.callTimeoutSeconds()).isEqualTo(19);
                    assertThat(properties.discoveryTimeoutSeconds()).isEqualTo(20);
                    assertThat(properties.connectTimeoutSeconds()).isEqualTo(21);
                    assertThat(properties.allowPrivateNetworks()).isFalse();
                });
    }

    @Test
    void missingSettingsRetainDefaults() {
        contextRunner.run(context -> {
            assertThat(context).hasSingleBean(ToolServerProperties.class);
            ToolServerProperties properties = context.getBean(ToolServerProperties.class);
            assertThat(properties.maxServersPerTenant()).isEqualTo(50);
            assertThat(properties.initTimeoutSeconds()).isEqualTo(15);
            assertThat(properties.callTimeoutSeconds()).isEqualTo(30);
            assertThat(properties.discoveryTimeoutSeconds()).isEqualTo(10);
            assertThat(properties.connectTimeoutSeconds()).isEqualTo(5);
            assertThat(properties.allowPrivateNetworks()).isFalse();
        });
    }

    @Test
    void compatibilityConstructorRemainsAvailable() {
        ToolServerProperties properties = new ToolServerProperties(2, 3, 4, 5, 6);
        assertThat(properties.allowPrivateNetworks()).isTrue();
        assertThat(properties.maxServersPerTenant()).isEqualTo(2);
    }

    @Configuration(proxyBeanMethods = false)
    @ConfigurationPropertiesScan(basePackageClasses = ToolServerProperties.class)
    static class PropertiesConfiguration {
    }
}
