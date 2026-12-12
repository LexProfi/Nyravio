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
 * domain-specific info tag. This key is mandatory for new encryptions.
 *
 * <p>A legacy dedicated key ({@code nyravio.admin.encryption-key}) is
 * supported for decryption only — ciphertext created before the
 * signing-derived key was introduced can still be read. The dedicated
 * key is never used for new writes.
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
    /** Minimum key material in bytes, matching TokenService. */
    private static final int MIN_SECRET_BYTES = 32;

    /** Signing-derived key — used for new encryption and primary decryption. */
    private final SecretKey primaryKey;
    /** Legacy dedicated key — used for decryption fallback only. */
    private final SecretKey legacyKey;
    private final boolean canEncrypt;
    private final SecureRandom secureRandom = new SecureRandom();
    private final Set<String> secretFieldPaths = java.util.concurrent.ConcurrentHashMap.newKeySet();

    public AdminConfigEncryption(
            SecretResolutionService secretService,
            @Value("${nyravio.identity.signing-secret:}") String signingSecretRef,
            @Value("${nyravio.admin.encryption-key:}") String dedicatedKeyRef) {

        SecretKey signingDerived = deriveSigningKey(signingSecretRef, secretService);
        SecretKey dedicatedDerived = deriveDedicatedKey(dedicatedKeyRef, secretService);

        if (signingDerived != null) {
            this.primaryKey = signingDerived;
            this.legacyKey = dedicatedDerived;
            this.canEncrypt = true;
            log.info("Admin config encryption: signing-secret-derived key active{}",
                    dedicatedDerived != null
                            ? " (legacy dedicated key available for decryption)" : "");
        } else if (dedicatedDerived != null) {
            this.primaryKey = null;
            this.legacyKey = dedicatedDerived;
            this.canEncrypt = false;
            log.info("Admin config encryption: dedicated key available "
                    + "for legacy decryption only — configure a signing "
                    + "secret to enable new secret storage");
        } else {
            this.primaryKey = null;
            this.legacyKey = null;
            this.canEncrypt = false;
            log.warn("No signing secret or dedicated encryption key "
                    + "configured — admin config secrets will NOT be "
                    + "encrypted at rest");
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

    public boolean isSecretField(String fieldPath) {
        return secretFieldPaths.contains(fieldPath);
    }

    public Set<String> getSecretFieldPaths() {
        return Set.copyOf(secretFieldPaths);
    }

    /**
     * Returns true if new secrets can be encrypted (signing-derived key
     * is available).
     */
    public boolean isEnabled() {
        return canEncrypt;
    }

    /**
     * Encrypts a plaintext value using the signing-derived primary key.
     * Returns {@code "enc:"} + Base64(IV || ciphertext).
     *
     * @throws ConfigurationRequiredException if the signing-derived key
     *         is not available (dedicated key alone is insufficient)
     */
    public String encrypt(String plaintext) {
        if (plaintext == null || plaintext.isEmpty()) {
            return plaintext;
        }
        if (!canEncrypt) {
            throw new ConfigurationRequiredException(
                    "Cannot store secret: signing-derived encryption key "
                    + "not available. Configure nyravio.identity.signing-secret "
                    + "(minimum " + MIN_SECRET_BYTES + " bytes).");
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
     * Decrypts an encrypted value. Tries the signing-derived primary key
     * first, then falls back to the legacy dedicated key. Unencrypted
     * values (no {@code "enc:"} prefix) pass through unchanged — this
     * allows safe handling of legacy plaintext.
     *
     * @throws ConfigurationRequiredException if no key is available at all
     * @throws IllegalStateException if decryption fails with all available keys
     */
    public String decrypt(String encryptedValue) {
        if (encryptedValue == null
                || !encryptedValue.startsWith(ENCRYPTED_PREFIX)) {
            return encryptedValue;
        }
        if (primaryKey == null && legacyKey == null) {
            log.error("Cannot decrypt — no encryption key configured "
                    + "but encrypted values exist in the store");
            throw new ConfigurationRequiredException(
                    "Cannot decrypt config value: no key configured");
        }
        Exception lastException = null;
        if (primaryKey != null) {
            try {
                return decryptWith(encryptedValue, primaryKey);
            } catch (Exception ex) {
                lastException = ex;
            }
        }
        if (legacyKey != null) {
            try {
                return decryptWith(encryptedValue, legacyKey);
            } catch (Exception ex) {
                lastException = ex;
            }
        }
        log.error("Decryption failed with all available keys");
        throw new IllegalStateException(
                "Failed to decrypt config value", lastException);
    }

    public boolean isEncrypted(String value) {
        return value != null && value.startsWith(ENCRYPTED_PREFIX);
    }

    // ---- key derivation ----

    /**
     * Derives the signing key using the same contract as TokenService:
     * resolve via {@link SecretResolutionService}, check byte length.
     */
    private static SecretKey deriveSigningKey(String signingSecretRef,
                                              SecretResolutionService secretService) {
        if (signingSecretRef == null || signingSecretRef.isBlank()) {
            return null;
        }
        String resolved;
        try {
            resolved = secretService.resolve(signingSecretRef);
        } catch (Exception e) {
            log.debug("Signing secret resolution failed: [{}]",
                    e.getClass().getSimpleName());
            return null;
        }
        byte[] secretBytes = resolved.getBytes(StandardCharsets.UTF_8);
        try {
            if (secretBytes.length < MIN_SECRET_BYTES) {
                return null;
            }
            return deriveAndWrap(secretBytes, HKDF_INFO_SIGNING);
        } finally {
            Arrays.fill(secretBytes, (byte) 0);
        }
    }

    private static final Set<String> SECRET_SCHEMES =
            Set.of("env", "file", "plain");

    /**
     * Derives the dedicated encryption key. Supports both scheme-prefixed
     * references and raw key strings for backward compatibility.
     */
    private static SecretKey deriveDedicatedKey(String dedicatedKeyRef,
                                                SecretResolutionService secretService) {
        if (dedicatedKeyRef == null || dedicatedKeyRef.isBlank()) {
            return null;
        }
        String resolved = resolveKeyValue(dedicatedKeyRef, secretService);
        byte[] keyBytes = resolved.getBytes(StandardCharsets.UTF_8);
        try {
            if (keyBytes.length < MIN_SECRET_BYTES) {
                throw new IllegalArgumentException(
                        "nyravio.admin.encryption-key must be at least "
                        + MIN_SECRET_BYTES + " bytes");
            }
            return deriveAndWrap(keyBytes, HKDF_INFO_DEDICATED);
        } finally {
            Arrays.fill(keyBytes, (byte) 0);
        }
    }

    private static SecretKey deriveAndWrap(byte[] rootKey, byte[] hkdfInfo) {
        byte[] derivedKey = hkdfSha256(rootKey, hkdfInfo, 32);
        SecretKey key = new SecretKeySpec(derivedKey, "AES");
        Arrays.fill(derivedKey, (byte) 0);
        return key;
    }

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
