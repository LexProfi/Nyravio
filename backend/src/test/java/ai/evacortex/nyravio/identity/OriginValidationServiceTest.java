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
import org.springframework.mock.web.MockHttpServletRequest;

class OriginValidationServiceTest {

    private final OriginValidationService service = new OriginValidationService();

    @Test
    void allowsWhenNoOriginOrReferer() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader("Host", "app.example.com");
        assertThat(service.isValidOrigin(request)).isTrue();
    }

    @Test
    void allowsMatchingOriginSameSchemeAndHost() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader("Host", "app.example.com");
        request.addHeader("Origin", "https://app.example.com");
        request.setScheme("https");
        request.setServerPort(443);
        assertThat(service.isValidOrigin(request)).isTrue();
    }

    @Test
    void rejectsCrossOrigin() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader("Host", "app.example.com");
        request.addHeader("Origin", "https://evil.com");
        request.setScheme("https");
        assertThat(service.isValidOrigin(request)).isFalse();
    }

    @Test
    void rejectsSameHostDifferentPort() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader("Host", "app.example.com:8080");
        request.addHeader("Origin", "https://app.example.com:9090");
        request.setScheme("https");
        assertThat(service.isValidOrigin(request)).isFalse();
    }

    @Test
    void allowsSameHostSamePort() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader("Host", "app.example.com:8443");
        request.addHeader("Origin", "https://app.example.com:8443");
        request.setScheme("https");
        assertThat(service.isValidOrigin(request)).isTrue();
    }

    @Test
    void matchesDefaultHttpsPort() {
        // Origin omits default port 443, Host also omits it.
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader("Host", "app.example.com");
        request.addHeader("Origin", "https://app.example.com");
        request.setScheme("https");
        request.setServerPort(443);
        assertThat(service.isValidOrigin(request)).isTrue();
    }

    @Test
    void matchesDefaultHttpPort() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader("Host", "app.example.com");
        request.addHeader("Origin", "http://app.example.com");
        request.setScheme("http");
        assertThat(service.isValidOrigin(request)).isTrue();
    }

    @Test
    void rejectsSameHostDifferentSchemePort() {
        // Origin is http (port 80), Host implies https (port 443)
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader("Host", "app.example.com");
        request.addHeader("Origin", "http://app.example.com");
        request.setScheme("https");
        assertThat(service.isValidOrigin(request)).isFalse();
    }

    @Test
    void handlesIPv6OriginAndHost() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader("Host", "[::1]:8080");
        request.addHeader("Origin", "http://[::1]:8080");
        request.setScheme("http");
        assertThat(service.isValidOrigin(request)).isTrue();
    }

    @Test
    void rejectsIPv6DifferentPort() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader("Host", "[::1]:8080");
        request.addHeader("Origin", "http://[::1]:9090");
        request.setScheme("http");
        assertThat(service.isValidOrigin(request)).isFalse();
    }

    @Test
    void doesNotTrustXForwardedHost() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader("Host", "app.example.com");
        request.addHeader("X-Forwarded-Host", "evil.com");
        request.addHeader("Origin", "https://evil.com");
        request.setScheme("https");
        // Should reject — the Origin matches X-Forwarded-Host but not the Host
        assertThat(service.isValidOrigin(request)).isFalse();
    }

    @Test
    void fallsBackToRefererWhenNoOrigin() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader("Host", "app.example.com");
        request.addHeader("Referer", "https://app.example.com/some/page");
        request.setScheme("https");
        request.setServerPort(443);
        assertThat(service.isValidOrigin(request)).isTrue();
    }

    @Test
    void rejectsCrossOriginReferer() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader("Host", "app.example.com");
        request.addHeader("Referer", "https://evil.com/some/page");
        request.setScheme("https");
        assertThat(service.isValidOrigin(request)).isFalse();
    }

    @Test
    void rejectsDefaultLocalhostAgainstCrossSchemeOrigin() {
        // No Host header → getServerName() returns default "localhost",
        // getServerPort() returns default 80, getScheme() returns "http".
        // Origin https://app.example.com mismatches on scheme and host.
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader("Origin", "https://app.example.com");
        assertThat(service.isValidOrigin(request)).isFalse();
    }

    @Test
    void rejectsWhenServerNameIsBlank() {
        // Defensive guard: serverName == null || serverName.isBlank().
        // In practice getServerName() defaults to "localhost", but the
        // guard protects against misconfigured containers/test setups.
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setServerName("");
        request.addHeader("Origin", "http://localhost");
        assertThat(service.isValidOrigin(request)).isFalse();
    }

    @Test
    void rejectsMalformedOrigin() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader("Host", "app.example.com");
        request.addHeader("Origin", "not-a-url");
        assertThat(service.isValidOrigin(request)).isFalse();
    }

    @Test
    void caseInsensitiveHostComparison() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader("Host", "APP.EXAMPLE.COM");
        request.addHeader("Origin", "https://app.example.com");
        request.setScheme("https");
        request.setServerPort(443);
        assertThat(service.isValidOrigin(request)).isTrue();
    }

    @Test
    void rejectsSameHostExplicitPortDifferentScheme() {
        // http://host:443 is NOT the same origin as https://host:443 —
        // scheme must be compared directly, not just via default port inference.
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader("Host", "app.example.com:443");
        request.addHeader("Origin", "http://app.example.com:443");
        request.setScheme("https");
        assertThat(service.isValidOrigin(request)).isFalse();
    }

    @Test
    void handlesIPv6WithoutPort() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader("Host", "[::1]");
        request.addHeader("Origin", "http://[::1]");
        request.setScheme("http");
        assertThat(service.isValidOrigin(request)).isTrue();
    }

    @Test
    void matchesExplicitDefaultPort() {
        // https://host:443 should match https://host (both effective port 443).
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader("Host", "app.example.com");
        request.addHeader("Origin", "https://app.example.com:443");
        request.setScheme("https");
        request.setServerPort(443);
        assertThat(service.isValidOrigin(request)).isTrue();
    }

    @Test
    void rejectsNullOriginHeader() {
        // Some browsers send "Origin: null" for privacy/redirects — treat as mismatch.
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader("Host", "app.example.com");
        request.addHeader("Origin", "null");
        request.setScheme("https");
        assertThat(service.isValidOrigin(request)).isFalse();
    }

    // ---- Reverse proxy tests ----

    @Test
    void matchesWhenReverseProxyRewritesServletAttributes() {
        // Simulate reverse proxy: Tomcat's RemoteIpValve has rewritten the
        // servlet attributes from X-Forwarded-* headers. The raw Host header
        // is not set — the valve provides serverName/serverPort/scheme.
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setServerName("app.example.com");
        request.setServerPort(443);
        request.setScheme("https");
        request.addHeader("Origin", "https://app.example.com");
        assertThat(service.isValidOrigin(request)).isTrue();
    }

    @Test
    void rejectsWhenReverseProxyAttributesNotRewritten() {
        // Proxy forwards internal host without valve rewriting. Only the
        // scheme was rewritten (from X-Forwarded-Proto) but the host/port
        // remain the internal values. Origin from the browser does not
        // match the internal host — correctly rejected.
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader("Host", "localhost:8080");
        request.setScheme("https");
        request.addHeader("Origin", "https://app.example.com");
        assertThat(service.isValidOrigin(request)).isFalse();
    }
}
