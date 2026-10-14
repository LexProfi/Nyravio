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
package ai.evacortex.nyravio.identity;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.core.io.ClassPathResource;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Service;

/**
 * BCrypt password hashing, verification and policy enforcement.
 * Note: BCrypt truncates input at 72 bytes.
 */
@Service
public class PasswordService {

    private static final int MIN_LENGTH = 8;
    private static final int MAX_LENGTH = 1024;

    private static final Set<String> COMMON_PASSWORDS = loadCommonPasswords();

    private final BCryptPasswordEncoder encoder;
    private final String dummyHash;

    public PasswordService(IdentityProperties properties) {
        this.encoder = new BCryptPasswordEncoder(properties.bcryptStrength());
        this.dummyHash = encoder.encode("dummy-password-for-timing-safety");
    }

    /** @throws PasswordPolicyException if the password violates the policy */
    public String hash(String rawPassword) {
        validatePolicy(rawPassword);
        return encoder.encode(rawPassword);
    }

    public boolean verify(String rawPassword, String storedHash) {
        return encoder.matches(rawPassword, storedHash);
    }

    /** Constant-time comparison against a dummy hash to prevent timing-based user enumeration. */
    public void verifyDummy(String rawPassword) {
        encoder.matches(rawPassword, dummyHash);
    }

    void validatePolicy(String password) {
        if (password == null || password.length() < MIN_LENGTH) {
            throw new PasswordPolicyException("Password must be at least " + MIN_LENGTH + " characters");
        }
        if (password.length() > MAX_LENGTH) {
            throw new PasswordPolicyException("Password must not exceed " + MAX_LENGTH + " characters");
        }
        boolean hasLetter = false;
        boolean hasDigit = false;
        for (int i = 0; i < password.length(); i++) {
            char c = password.charAt(i);
            if (Character.isLetter(c)) hasLetter = true;
            if (Character.isDigit(c)) hasDigit = true;
            if (hasLetter && hasDigit) break;
        }
        if (!hasLetter || !hasDigit) {
            throw new PasswordPolicyException("Password must contain at least one letter and one digit");
        }
        if (COMMON_PASSWORDS.contains(password.toLowerCase(java.util.Locale.ROOT))) {
            throw new PasswordPolicyException("This password is too common; please choose a stronger one");
        }
    }

    private static Set<String> loadCommonPasswords() {
        try (var reader = new BufferedReader(new InputStreamReader(
                new ClassPathResource("common-passwords.txt").getInputStream(),
                StandardCharsets.UTF_8))) {
            return reader.lines()
                    .map(String::strip)
                    .filter(line -> !line.isEmpty())
                    .map(line -> line.toLowerCase(java.util.Locale.ROOT))
                    .collect(Collectors.toUnmodifiableSet());
        } catch (IOException e) {
            throw new IllegalStateException("Failed to load common-passwords.txt from classpath", e);
        }
    }
}
