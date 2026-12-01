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
 * Validates the Origin (or Referer) header against the request's Host
 * header for cookie-authenticated endpoints. This provides
 * defense-in-depth CSRF protection on top of SameSite=Lax cookies.
 *
 * <p>Comparison uses the full normalized origin (scheme + host + effective
 * port). The {@code X-Forwarded-Host} header is intentionally NOT trusted
 * because it can be set by an attacker when there is no reverse proxy,
 * or spoofed through misconfigured proxies.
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
        String hostHeader = request.getHeader("Host");
        if (hostHeader == null || hostHeader.isBlank()) {
            return false;
        }

        try {
            URI originUri = URI.create(originOrReferer);
            String originScheme = originUri.getScheme();
            String originHost = originUri.getHost();
            if (originScheme == null || originHost == null) {
                return false;
            }

            // Construct a synthetic URI from the Host header to delegate bracket
            // stripping, port parsing and IPv6 normalization to java.net.URI
            // instead of manual string splitting.
            String requestScheme = request.getScheme();
            URI hostUri = URI.create(requestScheme + "://" + hostHeader);
            String requestHost = hostUri.getHost();
            if (requestHost == null) {
                return false;
            }

            int originPort = effectivePort(originScheme, originUri.getPort());
            int requestPort = effectivePort(requestScheme, hostUri.getPort());

            // Compare full normalized origin: scheme + host + effective port.
            // Scheme MUST be compared directly — without it, http://host:443 and
            // https://host:443 would wrongly be treated as the same origin.
            return originScheme.equalsIgnoreCase(requestScheme)
                    && originHost.equalsIgnoreCase(requestHost)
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
