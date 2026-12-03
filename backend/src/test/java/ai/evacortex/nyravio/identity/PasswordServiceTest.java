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

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

class PasswordServiceTest {

    private final PasswordService service = new PasswordService(
            new IdentityProperties(null, 0, 0, 4, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, null));

    @Test
    void hashProducesBcryptOutput() {
        String hash = service.hash("password1A");
        assertThat(hash).startsWith("$2a$04$");
    }

    @Test
    void verifyMatchesCorrectPassword() {
        String hash = service.hash("mySecret1");
        assertThat(service.verify("mySecret1", hash)).isTrue();
    }

    @Test
    void verifyRejectsWrongPassword() {
        String hash = service.hash("mySecret1");
        assertThat(service.verify("wrongPassword1", hash)).isFalse();
    }

    @Test
    void differentPasswordsProduceDifferentHashes() {
        String hash1 = service.hash("password1A");
        String hash2 = service.hash("password2B");
        assertThat(hash1).isNotEqualTo(hash2);
    }

    @Test
    void samePasswordProducesDifferentHashesDueToSalt() {
        String hash1 = service.hash("samePassword1");
        String hash2 = service.hash("samePassword1");
        assertThat(hash1).isNotEqualTo(hash2);
    }

    @Test
    void verifyDummyDoesNotThrow() {
        assertThatCode(() -> service.verifyDummy("anyPassword"))
                .doesNotThrowAnyException();
    }

    @Test
    void policyRejectsTooShortPassword() {
        assertThatThrownBy(() -> service.hash("short1"))
                .isInstanceOf(PasswordPolicyException.class)
                .hasMessageContaining("at least 8");
    }

    @Test
    void policyRejectsPasswordWithoutDigit() {
        assertThatThrownBy(() -> service.hash("allletters"))
                .isInstanceOf(PasswordPolicyException.class)
                .hasMessageContaining("letter and one digit");
    }

    @Test
    void policyRejectsPasswordWithoutLetter() {
        assertThatThrownBy(() -> service.hash("12345678"))
                .isInstanceOf(PasswordPolicyException.class)
                .hasMessageContaining("letter and one digit");
    }

    @Test
    void policyRejectsCommonPassword() {
        assertThatThrownBy(() -> service.hash("password123"))
                .isInstanceOf(PasswordPolicyException.class)
                .hasMessageContaining("too common");
    }

    @Test
    void policyRejectsTooLongPassword() {
        String longPassword = "a1" + "x".repeat(1023);
        assertThatThrownBy(() -> service.hash(longPassword))
                .isInstanceOf(PasswordPolicyException.class)
                .hasMessageContaining("must not exceed");
    }

    @Test
    void policyAcceptsStrongPassword() {
        assertThatCode(() -> service.hash("strongP4ssword"))
                .doesNotThrowAnyException();
    }
}
