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
package ai.evacortex.nyravio.startup;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import org.junit.jupiter.api.Test;

class NetworkAllowlistCheckerTest {

    @Test
    void allowsLoopbackIpv4() {
        var checker = new NetworkAllowlistChecker(List.of("127.0.0.1"));

        assertThat(checker.isAllowed("127.0.0.1")).isTrue();
    }

    @Test
    void allowsLoopbackIpv6Full() {
        var checker = new NetworkAllowlistChecker(List.of("0:0:0:0:0:0:0:1"));

        assertThat(checker.isAllowed("0:0:0:0:0:0:0:1")).isTrue();
    }

    @Test
    void allowsLoopbackIpv6Compressed() {
        var checker = new NetworkAllowlistChecker(List.of("::1"));

        assertThat(checker.isAllowed("::1")).isTrue();
    }

    @Test
    void rejectsNonAllowedAddress() {
        var checker = new NetworkAllowlistChecker(List.of("127.0.0.1", "::1"));

        assertThat(checker.isAllowed("10.0.0.5")).isFalse();
    }

    @Test
    void allowsCidrRange() {
        var checker = new NetworkAllowlistChecker(List.of("192.168.1.0/24"));

        assertThat(checker.isAllowed("192.168.1.100")).isTrue();
        assertThat(checker.isAllowed("192.168.1.0")).isTrue();
        assertThat(checker.isAllowed("192.168.1.255")).isTrue();
    }

    @Test
    void rejectsCidrOutOfRange() {
        var checker = new NetworkAllowlistChecker(List.of("192.168.1.0/24"));

        assertThat(checker.isAllowed("192.168.2.1")).isFalse();
        assertThat(checker.isAllowed("10.0.0.1")).isFalse();
    }

    @Test
    void allowsExactIpMatch() {
        var checker = new NetworkAllowlistChecker(List.of("10.20.30.40"));

        assertThat(checker.isAllowed("10.20.30.40")).isTrue();
        assertThat(checker.isAllowed("10.20.30.41")).isFalse();
    }

    @Test
    void rejectsNullAddress() {
        var checker = new NetworkAllowlistChecker(List.of("127.0.0.1"));

        assertThat(checker.isAllowed(null)).isFalse();
    }

    @Test
    void rejectsEmptyAddress() {
        var checker = new NetworkAllowlistChecker(List.of("127.0.0.1"));

        assertThat(checker.isAllowed("")).isFalse();
    }

    @Test
    void rejectsUnresolvableAddress() {
        var checker = new NetworkAllowlistChecker(List.of("127.0.0.1"));

        assertThat(checker.isAllowed("not-an-ip-address")).isFalse();
    }

    @Test
    void throwsOnInvalidAllowlistEntry() {
        assertThatThrownBy(() -> new NetworkAllowlistChecker(List.of("not-a-valid-address")))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Invalid address in network allowlist");
    }

    @Test
    void cidrWithSmallPrefix() {
        var checker = new NetworkAllowlistChecker(List.of("10.0.0.0/8"));

        assertThat(checker.isAllowed("10.255.255.255")).isTrue();
        assertThat(checker.isAllowed("10.0.0.1")).isTrue();
        assertThat(checker.isAllowed("11.0.0.1")).isFalse();
    }

    @Test
    void rejectsCidrPrefixZero() {
        assertThatThrownBy(() -> new NetworkAllowlistChecker(List.of("0.0.0.0/0")))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Invalid CIDR prefix length 0");
    }

    @Test
    void rejectsCidrPrefixExceedingAddressSize() {
        assertThatThrownBy(() -> new NetworkAllowlistChecker(List.of("192.168.1.0/33")))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Invalid CIDR prefix length 33");
    }

    @Test
    void rejectsNegativeCidrPrefix() {
        assertThatThrownBy(() -> new NetworkAllowlistChecker(List.of("10.0.0.0/-1")))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void rejectsMalformedCidrPrefix() {
        assertThatThrownBy(() -> new NetworkAllowlistChecker(List.of("192.168.1.0/abc")))
                .isInstanceOf(NumberFormatException.class);
    }

    @Test
    void multipleEntriesCombined() {
        var checker = new NetworkAllowlistChecker(List.of(
                "127.0.0.1", "::1", "192.168.0.0/16"));

        assertThat(checker.isAllowed("127.0.0.1")).isTrue();
        assertThat(checker.isAllowed("::1")).isTrue();
        assertThat(checker.isAllowed("192.168.50.10")).isTrue();
        assertThat(checker.isAllowed("172.16.0.1")).isFalse();
    }
}
