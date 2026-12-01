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
            String originHost = originUri.getHost();
            if (originHost == null) {
                return false;
            }
            String originScheme = originUri.getScheme();
            int originPort = effectivePort(originScheme, originUri.getPort());

            // Parse Host header — it may contain host:port.
            String requestHost;
            int requestPort;
            String stripped = stripBrackets(hostHeader);
            int colonPos = portSeparatorIndex(stripped);
            if (colonPos >= 0) {
                requestHost = stripped.substring(0, colonPos);
                requestPort = parsePort(stripped.substring(colonPos + 1));
            } else {
                requestHost = stripped;
                // Without a port in the Host header, infer from the request scheme.
                requestPort = effectivePort(request.getScheme(), -1);
            }

            // Normalize IPv6 — URI.getHost() strips brackets, but Host header
            // parsing above may leave them.
            requestHost = stripBrackets(requestHost);
            originHost = stripBrackets(originHost);

            if (!originHost.equalsIgnoreCase(requestHost)) {
                return false;
            }

            return originPort == requestPort;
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

    private static String stripBrackets(String host) {
        if (host.startsWith("[") && host.endsWith("]")) {
            return host.substring(1, host.length() - 1);
        }
        return host;
    }

    /**
     * Find the colon that separates host from port in a Host header value.
     * For IPv6 literals like {@code [::1]:8080}, the port separator is the
     * colon AFTER the closing bracket.
     */
    private static int portSeparatorIndex(String hostHeader) {
        // If the value contains a bracket (IPv6), only look after the last bracket.
        int bracketEnd = hostHeader.lastIndexOf(']');
        int searchFrom = bracketEnd >= 0 ? bracketEnd : 0;
        int colon = hostHeader.indexOf(':', searchFrom);
        return colon;
    }

    private static int parsePort(String portStr) {
        try {
            return Integer.parseInt(portStr.trim());
        } catch (NumberFormatException e) {
            return -1;
        }
    }
}
