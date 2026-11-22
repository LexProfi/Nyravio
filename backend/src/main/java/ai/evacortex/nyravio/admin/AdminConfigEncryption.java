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
package ai.evacortex.nyravio.admin;

import ai.evacortex.nyravio.secret.SecretResolutionService;
import jakarta.annotation.PostConstruct;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Base64;
import java.util.Set;
import javax.crypto.Cipher;
import javax.crypto.Mac;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * AES-256-GCM encryption for secret admin config fields.
 *
 * <p>Requires an independent encryption key ({@code NYRAVIO_ADMIN_ENCRYPTION_KEY})
 * of at least 32 characters.  The key is derived via HKDF-SHA256 before use.
 * Each encrypted value uses a unique 12-byte random IV prepended to the
 * ciphertext.  Encrypted form: {@code "enc:"} + Base64(IV || ciphertext).
 */
@Service
public class AdminConfigEncryption {

    private static final Logger log = LoggerFactory.getLogger(AdminConfigEncryption.class);

    private static final String ALGORITHM = "AES/GCM/NoPadding";
    private static final int GCM_TAG_BITS = 128;
    private static final int IV_BYTES = 12;
    private static final String ENCRYPTED_PREFIX = "enc:";
    private static final byte[] HKDF_INFO_DEDICATED =
            "nyravio-admin-config-encryption-v2".getBytes(StandardCharsets.UTF_8);
    private static final int MIN_DEDICATED_KEY_LENGTH = 32;

    private final SecretKey encryptionKey;
    private final boolean enabled;
    private final SecureRandom secureRandom = new SecureRandom();
    private final Set<String> secretFieldPaths = java.util.concurrent.ConcurrentHashMap.newKeySet();

    public AdminConfigEncryption(SecretResolutionService secretService,
                                 @org.springframework.beans.factory.annotation.Value(
                                         "${nyravio.admin.encryption-key:}")
                                 String dedicatedKeyRef) {
        if (dedicatedKeyRef == null || dedicatedKeyRef.isBlank()) {
            log.warn("NYRAVIO_ADMIN_ENCRYPTION_KEY is not set. "
                    + "Admin config secrets will NOT be encrypted at rest. "
                    + "Set this variable (minimum {} characters) before storing "
                    + "sensitive provider credentials.", MIN_DEDICATED_KEY_LENGTH);
            this.encryptionKey = null;
            this.enabled = false;
            return;
        }
        String dedicatedKey = resolveKeyValue(dedicatedKeyRef, secretService);
        if (dedicatedKey.length() < MIN_DEDICATED_KEY_LENGTH) {
            throw new IllegalArgumentException(
                    "nyravio.admin.encryption-key must be at least "
                    + MIN_DEDICATED_KEY_LENGTH + " characters");
        }
        byte[] rootKey = dedicatedKey.getBytes(StandardCharsets.UTF_8);
        byte[] derivedKey = hkdfSha256(rootKey, HKDF_INFO_DEDICATED, 32);
        this.encryptionKey = new SecretKeySpec(derivedKey, "AES");
        this.enabled = true;
        Arrays.fill(rootKey, (byte) 0);
        Arrays.fill(derivedKey, (byte) 0);
        log.info("Admin config encryption: using dedicated key");
    }

    @PostConstruct
    void registerBuiltInSecretFields() {
        registerSecretField("web_search.credential");
        registerSecretField("llm.provider.catalogue.credential");
        registerSecretField("toolserver.catalogue.auth.credential");
    }

    public void registerSecretField(String fieldPath) {
        secretFieldPaths.add(fieldPath);
    }

    /**
     * Returns true if the given field path is registered as a secret field.
     */
    public boolean isSecretField(String fieldPath) {
        return secretFieldPaths.contains(fieldPath);
    }

    /**
     * Returns all registered secret field paths.
     */
    public Set<String> getSecretFieldPaths() {
        return Set.copyOf(secretFieldPaths);
    }

    /**
     * Encrypts a plaintext value. Returns a Base64-encoded string prefixed with "enc:".
     * The IV is prepended to the ciphertext before Base64 encoding.
     */
    /**
     * Returns true if encryption is active (a valid key was provided at startup).
     */
    public boolean isEnabled() {
        return enabled;
    }

    public String encrypt(String plaintext) {
        if (plaintext == null || plaintext.isEmpty()) {
            return plaintext;
        }
        if (!enabled) {
            throw new ai.evacortex.nyravio.error.ConfigurationRequiredException(
                    "Cannot store secret: NYRAVIO_ADMIN_ENCRYPTION_KEY is not configured. "
                    + "Set this variable (minimum " + MIN_DEDICATED_KEY_LENGTH
                    + " characters) before saving credentials.");
        }
        try {
            byte[] iv = new byte[IV_BYTES];
            secureRandom.nextBytes(iv);

            Cipher cipher = Cipher.getInstance(ALGORITHM);
            cipher.init(Cipher.ENCRYPT_MODE, encryptionKey, new GCMParameterSpec(GCM_TAG_BITS, iv));

            byte[] ciphertext = cipher.doFinal(plaintext.getBytes(StandardCharsets.UTF_8));

            byte[] combined = new byte[iv.length + ciphertext.length];
            System.arraycopy(iv, 0, combined, 0, iv.length);
            System.arraycopy(ciphertext, 0, combined, iv.length, ciphertext.length);

            return ENCRYPTED_PREFIX + Base64.getEncoder().encodeToString(combined);
        } catch (Exception e) {
            throw new IllegalStateException("Failed to encrypt config value", e);
        }
    }

    /**
     * Decrypts an encrypted value. Expects "enc:" prefix followed by Base64-encoded
     * IV+ciphertext. Returns the original plaintext.
     * If the value is not encrypted (no "enc:" prefix), returns it unchanged.
     */
    public String decrypt(String encryptedValue) {
        if (encryptedValue == null || !encryptedValue.startsWith(ENCRYPTED_PREFIX)) {
            return encryptedValue;
        }
        if (!enabled) {
            log.error("Cannot decrypt admin config value — "
                    + "NYRAVIO_ADMIN_ENCRYPTION_KEY is not set but encrypted values exist. "
                    + "Set the same key that was used to encrypt these values.");
            throw new ai.evacortex.nyravio.error.ConfigurationRequiredException(
                    "Cannot decrypt config value: encryption key not configured");
        }
        try {
            byte[] combined = Base64.getDecoder().decode(
                    encryptedValue.substring(ENCRYPTED_PREFIX.length()));

            if (combined.length < IV_BYTES) {
                throw new IllegalArgumentException("Encrypted value too short");
            }

            byte[] iv = Arrays.copyOfRange(combined, 0, IV_BYTES);
            byte[] ciphertext = Arrays.copyOfRange(combined, IV_BYTES, combined.length);

            Cipher cipher = Cipher.getInstance(ALGORITHM);
            cipher.init(Cipher.DECRYPT_MODE, encryptionKey, new GCMParameterSpec(GCM_TAG_BITS, iv));

            byte[] plainBytes = cipher.doFinal(ciphertext);
            return new String(plainBytes, StandardCharsets.UTF_8);
        } catch (Exception e) {
            log.error("Failed to decrypt config value", e);
            throw new IllegalStateException("Failed to decrypt config value", e);
        }
    }

    /**
     * Returns true if the given value is encrypted (has the "enc:" prefix).
     */
    public boolean isEncrypted(String value) {
        return value != null && value.startsWith(ENCRYPTED_PREFIX);
    }

    private static final Set<String> SECRET_SCHEMES = Set.of("env", "file", "plain");

    /**
     * Resolves a key configuration value that may be either a raw key string
     * or a {@link SecretResolutionService} reference ({@code env:}, {@code file:},
     * {@code plain:}). Raw values are returned as-is — this allows users to set
     * the encryption key directly in {@code .env} without scheme prefixes.
     */
    private static String resolveKeyValue(String ref, SecretResolutionService service) {
        int colonIdx = ref.indexOf(':');
        if (colonIdx > 0) {
            String scheme = ref.substring(0, colonIdx);
            if (SECRET_SCHEMES.contains(scheme)) {
                return service.resolve(ref);
            }
        }
        return ref;
    }

    /**
     * Simplified HKDF-SHA256 extract+expand for key derivation.
     * Uses a zero-length salt (extract) and a single-block expand.
     */
    static byte[] hkdfSha256(byte[] inputKey, byte[] info, int outputLength) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");

            // Extract: PRK = HMAC-SHA256(salt, inputKey)
            // With empty salt, use a zero-filled key of hash length
            byte[] salt = new byte[32];
            mac.init(new SecretKeySpec(salt, "HmacSHA256"));
            byte[] prk = mac.doFinal(inputKey);

            // Expand: OKM = HMAC-SHA256(PRK, info || 0x01)
            mac.init(new SecretKeySpec(prk, "HmacSHA256"));
            mac.update(info);
            mac.update((byte) 0x01);
            byte[] okm = mac.doFinal();

            Arrays.fill(prk, (byte) 0);
            return Arrays.copyOf(okm, outputLength);
        } catch (Exception e) {
            throw new IllegalStateException("HKDF derivation failed", e);
        }
    }
}
