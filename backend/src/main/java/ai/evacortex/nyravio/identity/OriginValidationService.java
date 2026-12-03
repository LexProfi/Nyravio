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

import jakarta.servlet.http.HttpServletRequest;
import java.net.URI;
import org.springframework.stereotype.Component;

/**
 * Validates the Origin (or Referer) header against the servlet request's
 * host identity for cookie-authenticated endpoints. This provides
 * defense-in-depth CSRF protection on top of SameSite=Lax cookies.
 *
 * <p>Comparison uses the full normalized origin (scheme + host + effective
 * port) derived from the servlet request attributes ({@code getScheme()},
 * {@code getServerName()}, {@code getServerPort()}). When
 * {@code server.forward-headers-strategy: native} is enabled, Tomcat's
 * {@code RemoteIpValve} rewrites these attributes from the
 * {@code X-Forwarded-*} headers sent by a trusted reverse proxy. The
 * valve only trusts proxies from configured IP ranges, so untrusted
 * clients cannot spoof these values.
 *
 * <p>When neither Origin nor Referer is present, the request is allowed
 * through — SameSite=Lax cookies are not sent on cross-site POST
 * requests, which is the primary CSRF defense for cookie-only endpoints.
 */
@Component
public class OriginValidationService {

    /**
     * Returns {@code true} if the request's Origin (or Referer) matches
     * the Host, or if neither header is present (SameSite=Lax handles
     * that case). Returns {@code false} when Origin/Referer is present
     * but does not match.
     */
    public boolean isValidOrigin(HttpServletRequest request) {
        String origin = request.getHeader("Origin");
        if (origin != null && !origin.isBlank()) {
            return matchesHost(origin, request);
        }

        String referer = request.getHeader("Referer");
        if (referer != null && !referer.isBlank()) {
            return matchesHost(referer, request);
        }

        // Neither header present — SameSite=Lax provides protection.
        return true;
    }

    private static boolean matchesHost(String originOrReferer, HttpServletRequest request) {
        // Use servlet request attributes instead of the raw Host header.
        // These are rewritten by Tomcat's RemoteIpValve when
        // forward-headers-strategy: native is enabled — ensuring correct
        // comparison behind a TLS-terminating reverse proxy. Without a
        // proxy, they reflect the Host header values (same behavior).
        String requestScheme = request.getScheme();
        String serverName = request.getServerName();
        int serverPort = request.getServerPort();

        if (serverName == null || serverName.isBlank()) {
            return false;
        }

        try {
            URI originUri = URI.create(originOrReferer);
            String originScheme = originUri.getScheme();
            String originHost = originUri.getHost();
            if (originScheme == null || originHost == null) {
                return false;
            }

            int originPort = effectivePort(originScheme, originUri.getPort());
            int requestPort = effectivePort(requestScheme, serverPort);

            // Compare full normalized origin: scheme + host + effective port.
            // Scheme MUST be compared directly — without it, http://host:443 and
            // https://host:443 would wrongly be treated as the same origin.
            return originScheme.equalsIgnoreCase(requestScheme)
                    && originHost.equalsIgnoreCase(serverName)
                    && originPort == requestPort;
        } catch (Exception e) {
            return false;
        }
    }

    /**
     * Resolve the effective port: if the port is absent (-1), use the
     * default for the scheme (80 for http, 443 for https).
     */
    private static int effectivePort(String scheme, int port) {
        if (port > 0) return port;
        if ("https".equalsIgnoreCase(scheme)) return 443;
        if ("http".equalsIgnoreCase(scheme)) return 80;
        return -1;
    }
}
