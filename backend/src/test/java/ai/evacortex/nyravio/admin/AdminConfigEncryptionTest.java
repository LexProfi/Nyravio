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

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;

import ai.evacortex.nyravio.identity.IdentityProperties;
import ai.evacortex.nyravio.secret.SecretResolutionService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class AdminConfigEncryptionTest {

    @Mock private SecretResolutionService secretService;

    private AdminConfigEncryption encryption;

    @BeforeEach
    void setUp() {
        when(secretService.resolve(anyString()))
                .thenReturn("this-is-a-test-signing-secret-with-enough-length-for-testing-purposes");
        IdentityProperties props = new IdentityProperties(
                "plain:test-secret", 900, 604_800, 12, 5, 15, 60, 300, 30, 5, 3, 100);
        encryption = new AdminConfigEncryption(props, secretService, "");
    }

    @Test
    void encryptDecryptRoundTrip() {
        String plaintext = "super-secret-api-key-12345";
        String encrypted = encryption.encrypt(plaintext);

        assertThat(encrypted).startsWith("enc:");
        assertThat(encrypted).isNotEqualTo(plaintext);

        String decrypted = encryption.decrypt(encrypted);
        assertThat(decrypted).isEqualTo(plaintext);
    }

    @Test
    void encryptProducesDifferentCiphertextEachTime() {
        String plaintext = "same-plaintext";
        String enc1 = encryption.encrypt(plaintext);
        String enc2 = encryption.encrypt(plaintext);

        assertThat(enc1).isNotEqualTo(enc2);

        assertThat(encryption.decrypt(enc1)).isEqualTo(plaintext);
        assertThat(encryption.decrypt(enc2)).isEqualTo(plaintext);
    }

    @Test
    void encryptReturnsNullForNull() {
        assertThat(encryption.encrypt(null)).isNull();
    }

    @Test
    void encryptReturnsEmptyForEmpty() {
        assertThat(encryption.encrypt("")).isEmpty();
    }

    @Test
    void decryptReturnsUnencryptedValueAsIs() {
        assertThat(encryption.decrypt("plain-value")).isEqualTo("plain-value");
        assertThat(encryption.decrypt(null)).isNull();
    }

    @Test
    void isEncryptedDetectsPrefix() {
        assertThat(encryption.isEncrypted("enc:abc123")).isTrue();
        assertThat(encryption.isEncrypted("plain-value")).isFalse();
        assertThat(encryption.isEncrypted(null)).isFalse();
    }

    @Test
    void decryptRejectsCorruptedData() {
        assertThatThrownBy(() -> encryption.decrypt("enc:not-valid-base64!@#"))
                .isInstanceOf(Exception.class);
    }

    @Test
    void secretFieldRegistration() {
        assertThat(encryption.isSecretField("llm.apiKey")).isFalse();

        encryption.registerSecretField("llm.apiKey");
        assertThat(encryption.isSecretField("llm.apiKey")).isTrue();

        assertThat(encryption.getSecretFieldPaths()).contains("llm.apiKey");
    }

    @Test
    void hkdfProducesDeterministicOutput() {
        byte[] key = "test-key".getBytes();
        byte[] info = "test-info".getBytes();

        byte[] out1 = AdminConfigEncryption.hkdfSha256(key, info, 32);
        byte[] out2 = AdminConfigEncryption.hkdfSha256(key, info, 32);

        assertThat(out1).isEqualTo(out2);
        assertThat(out1).hasSize(32);
    }

    @Test
    void dedicatedKeyProducesDifferentEncryption() {
        // Raw key (no scheme prefix) is used directly — no secretService.resolve() call
        String dedicatedKey = "a-dedicated-encryption-key-that-is-at-least-32-characters-long";
        IdentityProperties props = new IdentityProperties(
                "plain:test-secret", 900, 604_800, 12, 5, 15, 60, 300, 30, 5, 3, 100);
        var dedicated = new AdminConfigEncryption(props, secretService, dedicatedKey);

        String plaintext = "test-secret-value";
        String encDefault = encryption.encrypt(plaintext);
        String encDedicated = dedicated.encrypt(plaintext);

        // Both decrypt correctly with their own key
        assertThat(encryption.decrypt(encDefault)).isEqualTo(plaintext);
        assertThat(dedicated.decrypt(encDedicated)).isEqualTo(plaintext);

        // Cross-decryption fails (different derived keys)
        assertThatThrownBy(() -> dedicated.decrypt(encDefault)).isInstanceOf(Exception.class);
    }

    @Test
    void dedicatedKeyRejectsShortKey() {
        // Raw key (no scheme prefix) is used directly — no secretService.resolve() call
        IdentityProperties props = new IdentityProperties(
                "plain:test-secret", 900, 604_800, 12, 5, 15, 60, 300, 30, 5, 3, 100);
        assertThatThrownBy(() -> new AdminConfigEncryption(props, secretService, "short"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("at least 32");
    }

    @Test
    void hkdfProducesDifferentOutputForDifferentInfo() {
        byte[] key = "test-key".getBytes();
        byte[] out1 = AdminConfigEncryption.hkdfSha256(key, "info-a".getBytes(), 32);
        byte[] out2 = AdminConfigEncryption.hkdfSha256(key, "info-b".getBytes(), 32);

        assertThat(out1).isNotEqualTo(out2);
    }
}
