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

    private static final String TEST_ENCRYPTION_KEY =
            "this-is-a-test-encryption-key-with-enough-length-for-testing-purposes";

    @BeforeEach
    void setUp() {
        encryption = new AdminConfigEncryption(secretService, TEST_ENCRYPTION_KEY);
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
    void differentKeyProducesDifferentEncryption() {
        String otherKey = "a-different-encryption-key-that-is-at-least-32-characters-long";
        var other = new AdminConfigEncryption(secretService, otherKey);

        String plaintext = "test-secret-value";
        String encDefault = encryption.encrypt(plaintext);
        String encOther = other.encrypt(plaintext);

        // Both decrypt correctly with their own key
        assertThat(encryption.decrypt(encDefault)).isEqualTo(plaintext);
        assertThat(other.decrypt(encOther)).isEqualTo(plaintext);

        // Cross-decryption fails (different derived keys)
        assertThatThrownBy(() -> other.decrypt(encDefault)).isInstanceOf(Exception.class);
    }

    @Test
    void rejectsShortKey() {
        assertThatThrownBy(() -> new AdminConfigEncryption(secretService, "short"))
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

    @Test
    void disabledModeWhenKeyBlank() {
        var disabled = new AdminConfigEncryption(secretService, "");
        assertThat(disabled.isEnabled()).isFalse();
    }

    @Test
    void disabledModeWhenKeyNull() {
        var disabled = new AdminConfigEncryption(secretService, null);
        assertThat(disabled.isEnabled()).isFalse();
    }

    @Test
    void disabledModeEncryptRejectsSecrets() {
        var disabled = new AdminConfigEncryption(secretService, "");
        assertThatThrownBy(() -> disabled.encrypt("my-secret"))
                .isInstanceOf(ai.evacortex.nyravio.error.ConfigurationRequiredException.class)
                .hasMessageContaining("NYRAVIO_ADMIN_ENCRYPTION_KEY");
    }

    @Test
    void disabledModeEncryptAllowsNullAndEmpty() {
        var disabled = new AdminConfigEncryption(secretService, "");
        assertThat(disabled.encrypt(null)).isNull();
        assertThat(disabled.encrypt("")).isEmpty();
    }

    @Test
    void disabledModeDecryptRejectsEncryptedValues() {
        var disabled = new AdminConfigEncryption(secretService, "");
        String encrypted = encryption.encrypt("test");
        assertThatThrownBy(() -> disabled.decrypt(encrypted))
                .isInstanceOf(ai.evacortex.nyravio.error.ConfigurationRequiredException.class)
                .hasMessageContaining("encryption key not configured");
    }

    @Test
    void disabledModeDecryptPassesThroughPlaintext() {
        var disabled = new AdminConfigEncryption(secretService, "");
        assertThat(disabled.decrypt("plain-value")).isEqualTo("plain-value");
        assertThat(disabled.decrypt(null)).isNull();
    }

    @Test
    void enabledWhenValidKey() {
        assertThat(encryption.isEnabled()).isTrue();
    }
}
