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
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class AdminConfigEncryptionTest {

    @Mock private SecretResolutionService secretService;

    private static final String TEST_SIGNING_SECRET =
            "test-signing-secret-must-be-at-least-32-characters-long";
    private static final String TEST_DEDICATED_KEY =
            "this-is-a-test-encryption-key-with-enough-length-for-testing-purposes";

    @Nested
    class SigningSecretDerived {

        private AdminConfigEncryption encryption;

        @BeforeEach
        void setUp() {
            encryption = new AdminConfigEncryption(
                    secretService, TEST_SIGNING_SECRET, "");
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
        void enabledWhenSigningSecretProvided() {
            assertThat(encryption.isEnabled()).isTrue();
        }

        @Test
        void cannotDecryptWithDifferentSigningSecret() {
            String encrypted = encryption.encrypt("test-secret");
            var other = new AdminConfigEncryption(
                    secretService,
                    "a-completely-different-signing-secret-of-sufficient-length",
                    "");
            assertThatThrownBy(() -> other.decrypt(encrypted))
                    .isInstanceOf(Exception.class);
        }
    }

    @Nested
    class DedicatedKeyOnly {

        private AdminConfigEncryption encryption;

        @BeforeEach
        void setUp() {
            encryption = new AdminConfigEncryption(
                    secretService, "", TEST_DEDICATED_KEY);
        }

        @Test
        void encryptDecryptRoundTrip() {
            String plaintext = "legacy-secret-value";
            String encrypted = encryption.encrypt(plaintext);

            assertThat(encrypted).startsWith("enc:");
            String decrypted = encryption.decrypt(encrypted);
            assertThat(decrypted).isEqualTo(plaintext);
        }

        @Test
        void enabledWithDedicatedKeyOnly() {
            assertThat(encryption.isEnabled()).isTrue();
        }

        @Test
        void rejectsShortDedicatedKey() {
            assertThatThrownBy(() -> new AdminConfigEncryption(
                    secretService, "", "short"))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("at least 32");
        }
    }

    @Nested
    class LegacyKeyFallback {

        @Test
        void decryptsLegacyCiphertextWhenBothKeysPresent() {
            // Encrypt with dedicated key only (simulates legacy ciphertext)
            var legacyEnc = new AdminConfigEncryption(
                    secretService, "", TEST_DEDICATED_KEY);
            String legacyCiphertext = legacyEnc.encrypt("legacy-secret");

            // New instance with both keys — primary is signing-derived
            var dualKey = new AdminConfigEncryption(
                    secretService, TEST_SIGNING_SECRET, TEST_DEDICATED_KEY);

            // Legacy ciphertext decrypts via fallback
            assertThat(dualKey.decrypt(legacyCiphertext))
                    .isEqualTo("legacy-secret");
        }

        @Test
        void newEncryptionUsesSigningDerivedKey() {
            var dualKey = new AdminConfigEncryption(
                    secretService, TEST_SIGNING_SECRET, TEST_DEDICATED_KEY);
            String encrypted = dualKey.encrypt("new-secret");

            // Signing-secret-only instance can decrypt (proves primary key
            // was used, not the dedicated key)
            var signingOnly = new AdminConfigEncryption(
                    secretService, TEST_SIGNING_SECRET, "");
            assertThat(signingOnly.decrypt(encrypted))
                    .isEqualTo("new-secret");

            // Dedicated-key-only instance cannot decrypt new ciphertext
            var dedicatedOnly = new AdminConfigEncryption(
                    secretService, "", TEST_DEDICATED_KEY);
            assertThatThrownBy(() -> dedicatedOnly.decrypt(encrypted))
                    .isInstanceOf(Exception.class);
        }

        @Test
        void failsWhenBothKeysMismatch() {
            var enc = new AdminConfigEncryption(
                    secretService, TEST_SIGNING_SECRET, "");
            String encrypted = enc.encrypt("test");

            // Different signing secret + different dedicated key
            var other = new AdminConfigEncryption(
                    secretService,
                    "other-signing-secret-at-least-32-chars-long-here",
                    "other-dedicated-key-also-at-least-32-chars-long-here");
            assertThatThrownBy(() -> other.decrypt(encrypted))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("primary and legacy keys exhausted");
        }
    }

    @Nested
    class DomainSeparation {

        @Test
        void signingAndDedicatedKeysDeriveDistinctKeys() {
            // Same raw material used as both signing secret and dedicated key
            String sameKey = "shared-key-material-at-least-32-characters-long-xx";
            var signingEnc = new AdminConfigEncryption(
                    secretService, sameKey, "");
            var dedicatedEnc = new AdminConfigEncryption(
                    secretService, "", sameKey);

            String encrypted = signingEnc.encrypt("domain-test");

            // Dedicated-key instance cannot decrypt because HKDF info
            // tags differ, producing different derived keys
            assertThatThrownBy(() -> dedicatedEnc.decrypt(encrypted))
                    .isInstanceOf(Exception.class);
        }

        @Test
        void hkdfProducesDifferentOutputForDifferentInfo() {
            byte[] key = "test-key".getBytes();
            byte[] out1 = AdminConfigEncryption.hkdfSha256(
                    key, "info-a".getBytes(), 32);
            byte[] out2 = AdminConfigEncryption.hkdfSha256(
                    key, "info-b".getBytes(), 32);

            assertThat(out1).isNotEqualTo(out2);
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
    }

    @Nested
    class DisabledMode {

        private AdminConfigEncryption disabled;

        @BeforeEach
        void setUp() {
            disabled = new AdminConfigEncryption(secretService, "", "");
        }

        @Test
        void disabledWhenNoKeysConfigured() {
            assertThat(disabled.isEnabled()).isFalse();
        }

        @Test
        void disabledWhenNullKeys() {
            var d = new AdminConfigEncryption(secretService, null, null);
            assertThat(d.isEnabled()).isFalse();
        }

        @Test
        void encryptRejectsSecrets() {
            assertThatThrownBy(() -> disabled.encrypt("my-secret"))
                    .isInstanceOf(
                            ai.evacortex.nyravio.error
                                    .ConfigurationRequiredException.class)
                    .hasMessageContaining("no encryption key available");
        }

        @Test
        void encryptAllowsNullAndEmpty() {
            assertThat(disabled.encrypt(null)).isNull();
            assertThat(disabled.encrypt("")).isEmpty();
        }

        @Test
        void decryptRejectsEncryptedValues() {
            var enc = new AdminConfigEncryption(
                    secretService, TEST_SIGNING_SECRET, "");
            String encrypted = enc.encrypt("test");
            assertThatThrownBy(() -> disabled.decrypt(encrypted))
                    .isInstanceOf(
                            ai.evacortex.nyravio.error
                                    .ConfigurationRequiredException.class)
                    .hasMessageContaining("encryption key not configured");
        }

        @Test
        void decryptPassesThroughPlaintext() {
            assertThat(disabled.decrypt("plain-value"))
                    .isEqualTo("plain-value");
            assertThat(disabled.decrypt(null)).isNull();
        }
    }

    @Nested
    class CommonBehavior {

        private AdminConfigEncryption encryption;

        @BeforeEach
        void setUp() {
            encryption = new AdminConfigEncryption(
                    secretService, TEST_SIGNING_SECRET, "");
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
            assertThat(encryption.decrypt("plain-value"))
                    .isEqualTo("plain-value");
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
            assertThatThrownBy(
                    () -> encryption.decrypt("enc:not-valid-base64!@#"))
                    .isInstanceOf(Exception.class);
        }

        @Test
        void secretFieldRegistration() {
            assertThat(encryption.isSecretField("llm.apiKey")).isFalse();

            encryption.registerSecretField("llm.apiKey");
            assertThat(encryption.isSecretField("llm.apiKey")).isTrue();

            assertThat(encryption.getSecretFieldPaths())
                    .contains("llm.apiKey");
        }
    }
}
