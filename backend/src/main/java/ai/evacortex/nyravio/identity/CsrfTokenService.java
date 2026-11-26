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

import ai.evacortex.nyravio.secret.SecretResolutionService;
import jakarta.annotation.PostConstruct;
import java.nio.charset.StandardCharsets;
import java.security.InvalidKeyException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.HexFormat;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.stereotype.Service;

/**
 * Generates and validates session-bound CSRF tokens using HMAC-SHA256.
 * The HMAC key is derived from the application signing secret with a
 * domain-specific salt, so CSRF tokens are not interchangeable with
 * other HMAC-based tokens in the system.
 */
@Service
public class CsrfTokenService {

    private static final String HMAC_ALGORITHM = "HmacSHA256";

    private final IdentityProperties properties;
    private final SecretResolutionService secretService;
    private volatile byte[] csrfKey;

    public CsrfTokenService(IdentityProperties properties, SecretResolutionService secretService) {
        this.properties = properties;
        this.secretService = secretService;
    }

    @PostConstruct
    void init() {
        String resolved = secretService.resolve(properties.signingSecret());
        byte[] secretBytes = resolved.getBytes(StandardCharsets.UTF_8);
        try {
            MessageDigest sha256 = MessageDigest.getInstance("SHA-256");
            sha256.update(secretBytes);
            sha256.update(":csrf-token".getBytes(StandardCharsets.UTF_8));
            this.csrfKey = sha256.digest();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 not available", e);
        } finally {
            Arrays.fill(secretBytes, (byte) 0);
        }
    }

    public String generate(String sessionId) {
        if (sessionId == null) {
            return null;
        }
        try {
            Mac mac = Mac.getInstance(HMAC_ALGORITHM);
            mac.init(new SecretKeySpec(csrfKey, HMAC_ALGORITHM));
            byte[] hash = mac.doFinal(sessionId.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash);
        } catch (NoSuchAlgorithmException | InvalidKeyException e) {
            throw new IllegalStateException("HMAC-SHA256 computation failed", e);
        }
    }

    public boolean validate(String sessionId, String token) {
        if (sessionId == null || token == null || token.isBlank()) {
            return false;
        }
        String expected = generate(sessionId);
        return MessageDigest.isEqual(
                expected.getBytes(StandardCharsets.UTF_8),
                token.getBytes(StandardCharsets.UTF_8));
    }
}
