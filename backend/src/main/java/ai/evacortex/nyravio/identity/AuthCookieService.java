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

import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.stereotype.Component;

/**
 * Centralized management of authentication cookies (refresh token and
 * trusted-device token). All controllers must use this service instead
 * of constructing cookies directly, so that cookie attributes (HttpOnly,
 * Secure, SameSite, Path) remain consistent across the application.
 */
@Component
public class AuthCookieService {

    public static final String REFRESH_TOKEN_COOKIE = "nyravio_rt";
    public static final String TRUSTED_DEVICE_COOKIE = "nyravio_tdt";
    static final String AUTH_COOKIE_PATH = "/api/auth";

    private final boolean secureCookies;
    private final long refreshTokenSeconds;
    private final int trustedDeviceTtlDays;

    public AuthCookieService(IdentityProperties properties) {
        this.secureCookies = Boolean.TRUE.equals(properties.secureCookies());
        this.refreshTokenSeconds = properties.refreshTokenSeconds();
        this.trustedDeviceTtlDays = properties.trustedDeviceTtlDays();
    }

    public void setRefreshTokenCookie(HttpServletResponse response, String token) {
        addCookie(response, REFRESH_TOKEN_COOKIE, token, (int) refreshTokenSeconds);
    }

    public void setRefreshTokenCookie(HttpServletResponse response, String token, long maxAgeSeconds) {
        addCookie(response, REFRESH_TOKEN_COOKIE, token, (int) maxAgeSeconds);
    }

    public void setTrustedDeviceCookie(HttpServletResponse response, String token) {
        addCookie(response, TRUSTED_DEVICE_COOKIE, token, trustedDeviceTtlDays * 86_400);
    }

    public void setTrustedDeviceCookie(HttpServletResponse response, String token, int ttlDays) {
        addCookie(response, TRUSTED_DEVICE_COOKIE, token, ttlDays * 86_400);
    }

    /** Clears only the session cookie (refresh token). Trusted-device cookie is preserved. */
    public void clearSessionCookies(HttpServletResponse response) {
        addCookie(response, REFRESH_TOKEN_COOKIE, "", 0);
    }

    /** Clears both session and trusted-device cookies (for account deletion, security epoch change). */
    public void clearAllAuthCookies(HttpServletResponse response) {
        addCookie(response, REFRESH_TOKEN_COOKIE, "", 0);
        addCookie(response, TRUSTED_DEVICE_COOKIE, "", 0);
    }

    public String getRefreshToken(HttpServletRequest request) {
        return getCookieValue(request, REFRESH_TOKEN_COOKIE);
    }

    public String getTrustedDeviceToken(HttpServletRequest request) {
        return getCookieValue(request, TRUSTED_DEVICE_COOKIE);
    }

    private void addCookie(HttpServletResponse response, String name, String value, int maxAge) {
        Cookie cookie = new Cookie(name, value);
        cookie.setHttpOnly(true);
        cookie.setSecure(secureCookies);
        cookie.setPath(AUTH_COOKIE_PATH);
        cookie.setMaxAge(maxAge);
        cookie.setAttribute("SameSite", "Lax");
        response.addCookie(cookie);
    }

    private static String getCookieValue(HttpServletRequest request, String name) {
        Cookie[] cookies = request.getCookies();
        if (cookies == null) return null;
        for (Cookie cookie : cookies) {
            if (name.equals(cookie.getName())) {
                return cookie.getValue();
            }
        }
        return null;
    }
}
