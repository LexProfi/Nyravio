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
package ai.evacortex.nyravio.net;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.net.Inet4Address;
import java.net.InetAddress;
import org.junit.jupiter.api.Test;

class OutboundEndpointValidatorTest {

    private final OutboundEndpointValidator validator = new OutboundEndpointValidator();

    @Test
    void rejectsNullUrl() {
        assertThatThrownBy(() -> validator.validate(null))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void rejectsBlankUrl() {
        assertThatThrownBy(() -> validator.validate("  "))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void rejectsFtpScheme() {
        assertThatThrownBy(() -> validator.validate("ftp://example.com/file"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void rejectsUrlWithCredentials() {
        assertThatThrownBy(() -> validator.validate("https://user:pass@example.com"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void isForbiddenBlocksLoopback() throws Exception {
        assertThat(OutboundEndpointValidator.isForbiddenAddress(
                InetAddress.getByName("127.0.0.1"))).isTrue();
    }

    @Test
    void isForbiddenBlocksLinkLocal() throws Exception {
        assertThat(OutboundEndpointValidator.isForbiddenAddress(
                InetAddress.getByName("169.254.1.1"))).isTrue();
    }

    @Test
    void isForbiddenBlocksSiteLocal() throws Exception {
        assertThat(OutboundEndpointValidator.isForbiddenAddress(
                InetAddress.getByName("192.168.1.1"))).isTrue();
        assertThat(OutboundEndpointValidator.isForbiddenAddress(
                InetAddress.getByName("10.0.0.1"))).isTrue();
        assertThat(OutboundEndpointValidator.isForbiddenAddress(
                InetAddress.getByName("172.16.0.1"))).isTrue();
    }

    @Test
    void isForbiddenBlocksMulticast() throws Exception {
        assertThat(OutboundEndpointValidator.isForbiddenAddress(
                InetAddress.getByName("224.0.0.1"))).isTrue();
    }

    @Test
    void isForbiddenBlocksCgnat() throws Exception {
        assertThat(OutboundEndpointValidator.isForbiddenAddress(
                InetAddress.getByName("100.64.0.1"))).isTrue();
        assertThat(OutboundEndpointValidator.isForbiddenAddress(
                InetAddress.getByName("100.127.255.255"))).isTrue();
    }

    @Test
    void isForbiddenBlocksBenchmarking() throws Exception {
        assertThat(OutboundEndpointValidator.isForbiddenAddress(
                InetAddress.getByName("198.18.0.1"))).isTrue();
    }

    @Test
    void isForbiddenAllowsPublicAddress() throws Exception {
        assertThat(OutboundEndpointValidator.isForbiddenAddress(
                InetAddress.getByName("8.8.8.8"))).isFalse();
        assertThat(OutboundEndpointValidator.isForbiddenAddress(
                InetAddress.getByName("1.1.1.1"))).isFalse();
    }

    @Test
    void isForbiddenBlocksIpv6Loopback() throws Exception {
        assertThat(OutboundEndpointValidator.isForbiddenAddress(
                InetAddress.getByName("::1"))).isTrue();
    }

    @Test
    void allowPrivateNetworksBypassesCheck() {
        assertThat(validator.isSafe("http://localhost:8080", true)).isTrue();
    }

    @Test
    void isSafeReturnsFalseForBadUrl() {
        assertThat(validator.isSafe("not-a-url")).isFalse();
    }

    @Test
    void isSafeReturnsTrueForPublicHttps() {
        assertThat(validator.isSafe("https://api.openai.com/v1/chat")).isTrue();
    }

    @Test
    void isForbiddenBlocksIpv6UniqueLocal() throws Exception {
        assertThat(OutboundEndpointValidator.isForbiddenAddress(
                InetAddress.getByName("fc00::1"))).isTrue();
        assertThat(OutboundEndpointValidator.isForbiddenAddress(
                InetAddress.getByName("fd12:3456:789a::1"))).isTrue();
    }

    @Test
    void isForbiddenBlocksZeroPrefix() throws Exception {
        assertThat(OutboundEndpointValidator.isForbiddenAddress(
                InetAddress.getByName("0.0.0.1"))).isTrue();
    }

    @Test
    void isForbiddenAllowsPublicIpv6() throws Exception {
        assertThat(OutboundEndpointValidator.isForbiddenAddress(
                InetAddress.getByName("2607:f8b0:4004:800::200e"))).isFalse();
    }

    @Test
    void rejectsUrlWithFragment() {
        assertThatThrownBy(() -> validator.validate("https://example.com#fragment"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void acceptsPublicHttpHostButRejectsMixedDnsAnswers() throws Exception {
        var external = InetAddress.getByName("93.184.216.34");
        var internal = InetAddress.getByName("192.168.1.1");
        try (var dns = org.mockito.Mockito.mockStatic(InetAddress.class)) {
            dns.<InetAddress[]>when(() -> InetAddress.getAllByName("provider.example"))
                    .thenReturn(new InetAddress[]{external})
                    .thenReturn(new InetAddress[]{external, internal});
            String url = "http://provider.example:8080/api";
            var uri = validator.validate(url);
            assertThat(uri.getHost()).isEqualTo("provider.example");
            assertThat(uri.getPort()).isEqualTo(8080);
            assertThatThrownBy(() -> validator.validate(url))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("prohibited network address");
        }
    }

    @Test
    void cgnatBoundaryEdgeCases() throws Exception {
        // Just below CGNAT range — should be allowed (100.63.x.x)
        assertThat(OutboundEndpointValidator.isForbiddenAddress(
                InetAddress.getByName("100.63.255.255"))).isFalse();
        // Just above CGNAT range — should be allowed (100.128.x.x)
        assertThat(OutboundEndpointValidator.isForbiddenAddress(
                InetAddress.getByName("100.128.0.0"))).isFalse();
    }

    @Test
    void isForbiddenBlocksTeredoTunnel() throws Exception {
        // Teredo tunnel: 2001:0000::/32 — encapsulates IPv4, bypass risk
        assertThat(OutboundEndpointValidator.isForbiddenAddress(
                InetAddress.getByName("2001:0000::1"))).isTrue();
        assertThat(OutboundEndpointValidator.isForbiddenAddress(
                InetAddress.getByName("2001:0000:4136:e378:8000:63bf:3fff:fdd2"))).isTrue();
    }

    @Test
    void isForbiddenBlocks6to4Tunnel() throws Exception {
        // 6to4: 2002::/16 — embeds arbitrary IPv4 destination
        assertThat(OutboundEndpointValidator.isForbiddenAddress(
                InetAddress.getByName("2002::1"))).isTrue();
        assertThat(OutboundEndpointValidator.isForbiddenAddress(
                InetAddress.getByName("2002:c0a8:0101::1"))).isTrue();
    }

    @Test
    void isForbiddenAllowsNonTunnel2001Prefixes() throws Exception {
        // 2001:db8::/32 (documentation) hits isLinkLocalAddress/isSiteLocalAddress
        // but 2001:0200::/23 (APNIC) should be allowed
        assertThat(OutboundEndpointValidator.isForbiddenAddress(
                InetAddress.getByName("2001:0200::1"))).isFalse();
        // General 2001:xxxx addresses (not 2001:0000) should be allowed
        assertThat(OutboundEndpointValidator.isForbiddenAddress(
                InetAddress.getByName("2001:4860:4860::8888"))).isFalse();
    }
}
