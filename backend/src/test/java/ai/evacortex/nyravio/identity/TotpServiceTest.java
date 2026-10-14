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

import org.junit.jupiter.api.Test;

class TotpServiceTest {

    @Test
    void base32RoundTrip() {
        byte[] original = {0x48, 0x65, 0x6C, 0x6C, 0x6F}; // "Hello"
        String encoded = TotpService.base32Encode(original);
        byte[] decoded = TotpService.base32Decode(encoded);
        assertThat(decoded).isEqualTo(original);
    }

    @Test
    void base32EncodeKnownVector() {
        // RFC 4648 test vector: "Hello" → "JBSWY3DP"
        // Note: our encoder doesn't add padding
        byte[] input = "Hello".getBytes();
        String encoded = TotpService.base32Encode(input);
        assertThat(encoded).startsWith("JBSWY3DP");
    }

    @Test
    void base32DecodeStripsNonBase32Characters() {
        // Dashes and spaces should be stripped
        byte[] decoded1 = TotpService.base32Decode("JBSWY3DP");
        byte[] decoded2 = TotpService.base32Decode("JBSW-Y3DP");
        assertThat(decoded1).isEqualTo(decoded2);
    }

    @Test
    void generateSecretProducesValidBase32() {
        // Can't test TotpService directly (needs Spring context for @PostConstruct),
        // but we can verify Base32 encode/decode consistency with known secret length
        byte[] secret = new byte[20];
        new java.security.SecureRandom().nextBytes(secret);
        String base32 = TotpService.base32Encode(secret);

        assertThat(base32).hasSize(32); // 20 bytes → 32 Base32 chars
        assertThat(base32).matches("[A-Z2-7]+");

        byte[] decoded = TotpService.base32Decode(base32);
        assertThat(decoded).isEqualTo(secret);
    }
}
