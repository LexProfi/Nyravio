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

import ai.evacortex.nyravio.error.ConfigurationRequiredException;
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
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

/**
 * AES-256-GCM encryption for secret admin config fields.
 *
 * <p>The primary encryption key is derived from the token signing secret
 * ({@code nyravio.identity.signing-secret}) via HKDF-SHA256 with a
 * domain-specific info tag, providing key separation without requiring
 * a dedicated encryption key.
 *
 * <p>For backward compatibility, ciphertext created with a legacy
 * dedicated encryption key ({@code nyravio.admin.encryption-key}) can
 * still be decrypted: on decryption failure with the primary key the
 * service falls back to the legacy key before reporting an error.
 * New encryptions always use the signing-derived key.
 *
 * <p>Each encrypted value uses a unique 12-byte random IV prepended
 * to the ciphertext.  Encrypted form: {@code "enc:"} + Base64(IV || ciphertext).
 */
@Service
public class AdminConfigEncryption {

    private static final Logger log = LoggerFactory.getLogger(AdminConfigEncryption.class);

    private static final String ALGORITHM = "AES/GCM/NoPadding";
    private static final int GCM_TAG_BITS = 128;
    private static final int IV_BYTES = 12;
    private static final String ENCRYPTED_PREFIX = "enc:";
    private static final byte[] HKDF_INFO_SIGNING =
            "nyravio-admin-config-signing-derived-v1".getBytes(StandardCharsets.UTF_8);
    private static final byte[] HKDF_INFO_DEDICATED =
            "nyravio-admin-config-encryption-v2".getBytes(StandardCharsets.UTF_8);
    private static final int MIN_KEY_LENGTH = 32;

    private final SecretKey primaryKey;
    private final SecretKey legacyKey;
    private final boolean enabled;
    private final SecureRandom secureRandom = new SecureRandom();
    private final Set<String> secretFieldPaths = java.util.concurrent.ConcurrentHashMap.newKeySet();

    public AdminConfigEncryption(
            SecretResolutionService secretService,
            @Value("${nyravio.identity.signing-secret:}") String signingSecretRef,
            @Value("${nyravio.admin.encryption-key:}") String dedicatedKeyRef) {

        SecretKey signingDerived = deriveKeyIfValid(
                signingSecretRef, secretService, HKDF_INFO_SIGNING);

        SecretKey dedicatedDerived = null;
        if (dedicatedKeyRef != null && !dedicatedKeyRef.isBlank()) {
            String dedicatedKey = resolveKeyValue(dedicatedKeyRef, secretService);
            if (dedicatedKey.length() < MIN_KEY_LENGTH) {
                throw new IllegalArgumentException(
                        "nyravio.admin.encryption-key must be at least "
                        + MIN_KEY_LENGTH + " characters");
            }
            dedicatedDerived = deriveAndWrap(dedicatedKey, HKDF_INFO_DEDICATED);
        }

        if (signingDerived != null) {
            this.primaryKey = signingDerived;
            this.legacyKey = dedicatedDerived;
            this.enabled = true;
            log.info("Admin config encryption: signing-secret-derived key active{}",
                    dedicatedDerived != null
                            ? " (legacy dedicated key available for decryption)" : "");
        } else if (dedicatedDerived != null) {
            this.primaryKey = dedicatedDerived;
            this.legacyKey = null;
            this.enabled = true;
            log.info("Admin config encryption: dedicated key active");
        } else {
            this.primaryKey = null;
            this.legacyKey = null;
            this.enabled = false;
            log.warn("No signing secret or dedicated encryption key configured. "
                    + "Admin config secrets will NOT be encrypted at rest.");
        }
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
     * Returns true if encryption is active (a valid key was derived at startup).
     */
    public boolean isEnabled() {
        return enabled;
    }

    /**
     * Encrypts a plaintext value using the primary key. Returns a
     * Base64-encoded string prefixed with {@code "enc:"}. The IV is
     * prepended to the ciphertext before Base64 encoding.
     */
    public String encrypt(String plaintext) {
        if (plaintext == null || plaintext.isEmpty()) {
            return plaintext;
        }
        if (!enabled) {
            throw new ConfigurationRequiredException(
                    "Cannot store secret: no encryption key available. "
                    + "Configure nyravio.identity.signing-secret or "
                    + "nyravio.admin.encryption-key (minimum "
                    + MIN_KEY_LENGTH + " characters).");
        }
        try {
            byte[] iv = new byte[IV_BYTES];
            secureRandom.nextBytes(iv);

            Cipher cipher = Cipher.getInstance(ALGORITHM);
            cipher.init(Cipher.ENCRYPT_MODE, primaryKey,
                    new GCMParameterSpec(GCM_TAG_BITS, iv));

            byte[] ciphertext = cipher.doFinal(
                    plaintext.getBytes(StandardCharsets.UTF_8));

            byte[] combined = new byte[iv.length + ciphertext.length];
            System.arraycopy(iv, 0, combined, 0, iv.length);
            System.arraycopy(ciphertext, 0, combined, iv.length,
                    ciphertext.length);

            return ENCRYPTED_PREFIX
                    + Base64.getEncoder().encodeToString(combined);
        } catch (Exception e) {
            throw new IllegalStateException(
                    "Failed to encrypt config value", e);
        }
    }

    /**
     * Decrypts an encrypted value. Expects {@code "enc:"} prefix followed
     * by Base64-encoded IV+ciphertext. Returns the original plaintext.
     *
     * <p>If the primary key fails (e.g. the value was encrypted with a
     * legacy dedicated key), falls back to the legacy key before reporting
     * an error. Unencrypted values (no prefix) pass through unchanged.
     */
    public String decrypt(String encryptedValue) {
        if (encryptedValue == null
                || !encryptedValue.startsWith(ENCRYPTED_PREFIX)) {
            return encryptedValue;
        }
        if (!enabled) {
            log.error("Cannot decrypt admin config value — "
                    + "no encryption key configured but encrypted "
                    + "values exist in the store");
            throw new ConfigurationRequiredException(
                    "Cannot decrypt config value: encryption key "
                    + "not configured");
        }
        try {
            return decryptWith(encryptedValue, primaryKey);
        } catch (Exception primaryEx) {
            if (legacyKey != null) {
                try {
                    return decryptWith(encryptedValue, legacyKey);
                } catch (Exception legacyEx) {
                    log.error("Decryption failed with both primary "
                            + "and legacy keys");
                    throw new IllegalStateException(
                            "Failed to decrypt config value "
                            + "(primary and legacy keys exhausted)",
                            primaryEx);
                }
            }
            log.error("Failed to decrypt config value");
            throw new IllegalStateException(
                    "Failed to decrypt config value", primaryEx);
        }
    }

    /**
     * Returns true if the given value is encrypted (has the "enc:" prefix).
     */
    public boolean isEncrypted(String value) {
        return value != null && value.startsWith(ENCRYPTED_PREFIX);
    }

    // ---- key derivation helpers ----

    private static final Set<String> SECRET_SCHEMES =
            Set.of("env", "file", "plain");

    /**
     * Derives an AES-256 key from the given key reference if it is
     * non-blank and at least {@link #MIN_KEY_LENGTH} characters after
     * resolution. Returns {@code null} otherwise (not an error —
     * the key source is optional).
     */
    private static SecretKey deriveKeyIfValid(
            String keyRef, SecretResolutionService secretService,
            byte[] hkdfInfo) {
        if (keyRef == null || keyRef.isBlank()) {
            return null;
        }
        String resolved = resolveKeyValue(keyRef, secretService);
        if (resolved.length() < MIN_KEY_LENGTH) {
            return null;
        }
        return deriveAndWrap(resolved, hkdfInfo);
    }

    private static SecretKey deriveAndWrap(String keyMaterial,
                                           byte[] hkdfInfo) {
        byte[] rootKey = keyMaterial.getBytes(StandardCharsets.UTF_8);
        byte[] derivedKey = hkdfSha256(rootKey, hkdfInfo, 32);
        SecretKey key = new SecretKeySpec(derivedKey, "AES");
        Arrays.fill(rootKey, (byte) 0);
        Arrays.fill(derivedKey, (byte) 0);
        return key;
    }

    /**
     * Resolves a key configuration value that may be either a raw key string
     * or a {@link SecretResolutionService} reference ({@code env:}, {@code file:},
     * {@code plain:}). Raw values are returned as-is — this allows users to set
     * the encryption key directly in {@code .env} without scheme prefixes.
     */
    private static String resolveKeyValue(String ref,
                                          SecretResolutionService service) {
        int colonIdx = ref.indexOf(':');
        if (colonIdx > 0) {
            String scheme = ref.substring(0, colonIdx);
            if (SECRET_SCHEMES.contains(scheme)) {
                return service.resolve(ref);
            }
        }
        return ref;
    }

    private String decryptWith(String encryptedValue, SecretKey key)
            throws Exception {
        byte[] combined = Base64.getDecoder().decode(
                encryptedValue.substring(ENCRYPTED_PREFIX.length()));

        if (combined.length < IV_BYTES) {
            throw new IllegalArgumentException("Encrypted value too short");
        }

        byte[] iv = Arrays.copyOfRange(combined, 0, IV_BYTES);
        byte[] ciphertext = Arrays.copyOfRange(combined, IV_BYTES,
                combined.length);

        Cipher cipher = Cipher.getInstance(ALGORITHM);
        cipher.init(Cipher.DECRYPT_MODE, key,
                new GCMParameterSpec(GCM_TAG_BITS, iv));

        byte[] plainBytes = cipher.doFinal(ciphertext);
        return new String(plainBytes, StandardCharsets.UTF_8);
    }

    /**
     * Simplified HKDF-SHA256 extract+expand for key derivation.
     * Uses a zero-length salt (extract) and a single-block expand.
     */
    static byte[] hkdfSha256(byte[] inputKey, byte[] info,
                             int outputLength) {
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
