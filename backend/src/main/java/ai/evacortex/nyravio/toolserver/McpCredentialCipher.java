/*
 * Nyravio — Open-Source AI Workspace
 * Copyright (c) 2026 Aleksandr Listopad. Developed by EvaCortex Lab.
 * SPDX-License-Identifier: Apache-2.0
 */
package ai.evacortex.nyravio.toolserver;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;
import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

/**
 * Encrypts credentials using owner-bound AES-256-GCM. The keyring is
 * configured by NYRAVIO_MCP_MASTER_KEYS as keyId=base64(32 bytes).
 * Multiple comma-separated keys allow zero-downtime key rotation.
 */
@Service
public class McpCredentialCipher {
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final String PREFIX = "enc:v1:";
    private final Map<String, SecretKeySpec> keyring;
    private final String activeKey;

    public McpCredentialCipher(@Value("$" + "{nyravio.mcp.master-keys:}") String keyConfig) {
        Map<String, SecretKeySpec> keys = new LinkedHashMap<>();
        if (keyConfig != null && !keyConfig.isBlank()) {
            for (String item : keyConfig.split(",")) {
                String[] pair = item.strip().split("=", 2);
                if (pair.length != 2 || !pair[0].matches("[A-Za-z0-9_-]{1,32}")) {
                    throw new IllegalStateException("Invalid MCP keyring configuration");
                }
                byte[] raw = Base64.getDecoder().decode(pair[1].strip());
                if (raw.length != 32 || keys.containsKey(pair[0])) {
                    throw new IllegalStateException("MCP encryption keys must be unique 256-bit values");
                }
                keys.put(pair[0], new SecretKeySpec(raw, "AES"));
                java.util.Arrays.fill(raw, (byte) 0);
            }
        }
        keyring = Map.copyOf(keys);
        activeKey = keys.isEmpty() ? null : keys.keySet().iterator().next();
    }

    public boolean configured() {
        return activeKey != null;
    }

    public boolean needsRotation(String value) {
        return value != null && !value.isEmpty()
                && (!value.startsWith(PREFIX)
                    || !value.startsWith(PREFIX + activeKey + ":"));
    }

    public String encrypt(String secret, String tenantId, String ownerType,
                          String ownerId, String connectionId) {
        if (secret == null || secret.isEmpty()) {
            return null;
        }
        requireKey();
        try {
            byte[] nonce = new byte[12];
            RANDOM.nextBytes(nonce);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, keyring.get(activeKey),
                    new GCMParameterSpec(128, nonce));
            cipher.updateAAD(aad(tenantId, ownerType, ownerId, connectionId));
            byte[] encrypted = cipher.doFinal(secret.getBytes(StandardCharsets.UTF_8));
            byte[] packed = new byte[nonce.length + encrypted.length];
            System.arraycopy(nonce, 0, packed, 0, nonce.length);
            System.arraycopy(encrypted, 0, packed, nonce.length, encrypted.length);
            return PREFIX + activeKey + ":"
                    + Base64.getUrlEncoder().withoutPadding().encodeToString(packed);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("MCP secret encryption failed", e);
        }
    }

    public String decrypt(String stored, String tenantId, String ownerType,
                          String ownerId, String connectionId) {
        if (stored == null || stored.isEmpty()) {
            return null;
        }
        requireKey();
        if (!stored.startsWith(PREFIX)) {
            if (stored.startsWith("enc:")) {
                throw new IllegalStateException("Unknown MCP credential ciphertext format");
            }
            // Legacy plaintext is accepted only for one-time migration with
            // a configured key. No new writes may store it unencrypted.
            return stored;
        }
        String suffix = stored.substring(PREFIX.length());
        int split = suffix.indexOf(':');
        if (split < 1) {
            throw new IllegalStateException("Corrupt MCP ciphertext envelope");
        }
        String keyId = suffix.substring(0, split);
        SecretKeySpec key = keyring.get(keyId);
        if (key == null) {
            throw new IllegalStateException("MCP credential key unavailable: " + keyId);
        }
        try {
            byte[] bytes = Base64.getUrlDecoder().decode(suffix.substring(split + 1));
            if (bytes.length < 12 + 16) {
                throw new IllegalStateException("Truncated MCP ciphertext");
            }
            byte[] nonce = java.util.Arrays.copyOfRange(bytes, 0, 12);
            byte[] encrypted = java.util.Arrays.copyOfRange(bytes, 12, bytes.length);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(128, nonce));
            cipher.updateAAD(aad(tenantId, ownerType, ownerId, connectionId));
            return new String(cipher.doFinal(encrypted), StandardCharsets.UTF_8);
        } catch (GeneralSecurityException | IllegalArgumentException badCiphertext) {
            throw new IllegalStateException("MCP credential authentication failed",
                    badCiphertext);
        }
    }

    private void requireKey() {
        if (activeKey == null) {
            throw new IllegalStateException(
                    "MCP credential protection requires NYRAVIO_MCP_MASTER_KEYS");
        }
    }

    private static byte[] aad(String tenant, String kind, String owner, String id) {
        if (tenant == null || kind == null || owner == null || id == null) {
            throw new IllegalArgumentException("MCP credential identity must be complete");
        }
        return (tenant + "\u0000" + kind + "\u0000" + owner + "\u0000" + id)
                .getBytes(StandardCharsets.UTF_8);
    }
}
