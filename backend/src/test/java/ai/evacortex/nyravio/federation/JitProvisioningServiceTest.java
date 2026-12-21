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

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ai.evacortex.nyravio.identity.PasswordService;
import ai.evacortex.nyravio.identity.Role;
import ai.evacortex.nyravio.identity.User;
import ai.evacortex.nyravio.identity.UserRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

@SpringBootTest
@ActiveProfiles("test")
class JitProvisioningServiceTest {

    @Autowired private JitProvisioningService jitService;
    @Autowired private UserRepository userRepository;
    @Autowired private PasswordService passwordService;

    private FederationProvider provider;

    @BeforeEach
    void setUp() {
        provider = new FederationProvider("test-tenant", "Test IdP", FederationProtocol.OIDC);
        provider.setDefaultRole("USER");
        provider.setJitProvisioning(true);
    }

    @AfterEach
    void tearDown() {
        userRepository.deleteAll();
    }

    @Test
    void createsNewUserOnFirstSsoLogin() {
        User user = jitService.provisionOrMatch("new@example.com", "New User", "test-tenant", provider);

        assertThat(user.getId()).isNotNull();
        assertThat(user.getEmail()).isEqualTo("new@example.com");
        assertThat(user.getDisplayName()).isEqualTo("New User");
        assertThat(user.getRole()).isEqualTo(Role.USER);
        assertThat(user.isEnabled()).isTrue();
    }

    @Test
    void returnsExistingUserAndUpdatesDisplayName() {
        User existing = new User("test-tenant", "existing@example.com", "Existing",
                passwordService.hash("password123A"), Role.USER);
        userRepository.save(existing);

        User matched = jitService.provisionOrMatch("existing@example.com", "Different Name",
                "test-tenant", provider);

        assertThat(matched.getId()).isEqualTo(existing.getId());
        assertThat(matched.getDisplayName()).isEqualTo("Different Name");
    }

    @ParameterizedTest
    @ValueSource(strings = {"SYSTEM_ADMIN", "UNKNOWN_ROLE"})
    void unsafeProviderDefaultsCannotElevateNewUsers(String configuredRole) {
        provider.setDefaultRole(configuredRole);

        User user = jitService.provisionOrMatch("new@example.com", "New User", "test-tenant", provider);

        assertThat(userRepository.findById(user.getId()).orElseThrow().getRole()).isEqualTo(Role.USER);
    }

    @Test
    void disabledUserBlocksSso() {
        User disabled = new User("test-tenant", "disabled@example.com", "Disabled",
                passwordService.hash("password123A"), Role.USER);
        disabled.setEnabled(false);
        userRepository.save(disabled);

        assertThatThrownBy(() -> jitService.provisionOrMatch(
                "disabled@example.com", "Disabled", "test-tenant", provider))
                .isInstanceOf(SsoAuthenticationException.class)
                .hasMessageContaining("disabled");
    }

    @Test
    void jitDisabledBlocksNewUserCreation() {
        provider.setJitProvisioning(false);

        assertThatThrownBy(() -> jitService.provisionOrMatch(
                "new@example.com", "New User", "test-tenant", provider))
                .isInstanceOf(SsoAuthenticationException.class)
                .hasMessageContaining("JIT provisioning is disabled");
    }

    @Test
    void normalizesEmailToLowerCase() {
        User user = jitService.provisionOrMatch("UPPER@EXAMPLE.COM", "Test", "test-tenant", provider);
        assertThat(user.getEmail()).isEqualTo("upper@example.com");
    }

    @Test
    void usesEmailAsDisplayNameWhenNull() {
        User user = jitService.provisionOrMatch("noname@example.com", null, "test-tenant", provider);
        assertThat(user.getDisplayName()).isEqualTo("noname@example.com");
    }

    @Test
    void preservesDisplayNameWhenNewValueIsNull() {
        User existing = new User("test-tenant", "keep@example.com", "Original Name",
                passwordService.hash("password123A"), Role.USER);
        userRepository.save(existing);

        User matched = jitService.provisionOrMatch("keep@example.com", null, "test-tenant", provider);

        assertThat(matched.getId()).isEqualTo(existing.getId());
        assertThat(matched.getDisplayName()).isEqualTo("Original Name");
    }

    @Test
    void preservesDisplayNameWhenUnchanged() {
        User existing = new User("test-tenant", "same@example.com", "Same Name",
                passwordService.hash("password123A"), Role.USER);
        userRepository.save(existing);

        User matched = jitService.provisionOrMatch("same@example.com", "Same Name",
                "test-tenant", provider);

        assertThat(matched.getId()).isEqualTo(existing.getId());
        assertThat(matched.getDisplayName()).isEqualTo("Same Name");
    }
}
