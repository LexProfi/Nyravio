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

import ai.evacortex.nyravio.identity.PasswordService;
import ai.evacortex.nyravio.identity.Role;
import ai.evacortex.nyravio.identity.User;
import ai.evacortex.nyravio.identity.UserRepository;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.Locale;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class JitProvisioningService {

    private static final Logger log = LoggerFactory.getLogger(JitProvisioningService.class);
    private static final int RANDOM_PASSWORD_BYTES = 32;

    private final UserRepository userRepository;
    private final PasswordService passwordService;
    private final SecureRandom secureRandom = new SecureRandom();

    public JitProvisioningService(UserRepository userRepository, PasswordService passwordService) {
        this.userRepository = userRepository;
        this.passwordService = passwordService;
    }

    @Transactional
    public User provisionOrMatch(String email, String displayName, String tenantId,
                                 FederationProvider provider) {
        String normalizedEmail = email.toLowerCase(Locale.ROOT);

        return userRepository.findByTenantIdAndEmail(tenantId, normalizedEmail)
                .map(existing -> {
                    if (!existing.isEnabled()) {
                        throw new SsoAuthenticationException("Account is disabled");
                    }
                    if (displayName != null && !displayName.isBlank()
                            && !displayName.equals(existing.getDisplayName())) {
                        existing.setDisplayName(displayName);
                        userRepository.save(existing);
                    }
                    log.info("SSO matched existing user (userId={}, tenant={})",
                            existing.getId(), tenantId);
                    return existing;
                })
                .orElseGet(() -> {
                    if (!provider.isJitProvisioning()) {
                        throw new SsoAuthenticationException(
                                "User not found and JIT provisioning is disabled");
                    }
                    try {
                        return createUser(normalizedEmail, displayName, tenantId, provider);
                    } catch (DataIntegrityViolationException e) {
                        log.debug("Concurrent JIT provisioning detected, retrying lookup (email={})", normalizedEmail);
                        return userRepository.findByTenantIdAndEmail(tenantId, normalizedEmail)
                                .filter(User::isEnabled)
                                .orElseThrow(() -> new SsoAuthenticationException("Account is disabled"));
                    }
                });
    }

    private User createUser(String email, String displayName, String tenantId,
                            FederationProvider provider) {
        String effectiveDisplayName = displayName != null && !displayName.isBlank()
                ? displayName : email;

        Role role;
        try {
            role = Role.valueOf(provider.getDefaultRole());
        } catch (IllegalArgumentException e) {
            role = Role.USER;
        }
        if (role == Role.SYSTEM_ADMIN) {
            log.warn("Provider {} has defaultRole=SYSTEM_ADMIN, falling back to USER", provider.getId());
            role = Role.USER;
        }

        String randomPassword = generateRandomPassword();
        String passwordHash = passwordService.hash(randomPassword);

        User user = new User(tenantId, email, effectiveDisplayName, passwordHash, role);
        User saved = userRepository.save(user);

        log.info("JIT provisioned new user (userId={}, tenant={}, provider={})",
                saved.getId(), tenantId, provider.getProviderName());
        return saved;
    }

    private String generateRandomPassword() {
        byte[] bytes = new byte[RANDOM_PASSWORD_BYTES];
        secureRandom.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes) + "Aa1!";
    }
}
