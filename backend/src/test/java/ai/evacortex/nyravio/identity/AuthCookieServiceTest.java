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

import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

class AuthCookieServiceTest {

    private static IdentityProperties secureProps() {
        return new IdentityProperties(
                null, 900, 604800, 4, 5, 15, 60, 300, 30, 0,
                0, 0, 0, 0, 0, 0, 0, 0, 0, 0, true);
    }

    private static IdentityProperties insecureProps() {
        return new IdentityProperties(
                null, 900, 604800, 4, 5, 15, 60, 300, 30, 0,
                0, 0, 0, 0, 0, 0, 0, 0, 0, 0, false);
    }

    @Test
    void setRefreshTokenCookieSetsCorrectAttributes() {
        AuthCookieService service = new AuthCookieService(secureProps());
        MockHttpServletResponse response = new MockHttpServletResponse();

        service.setRefreshTokenCookie(response, "test-token");

        Cookie cookie = response.getCookie(AuthCookieService.REFRESH_TOKEN_COOKIE);
        assertThat(cookie).isNotNull();
        assertThat(cookie.getValue()).isEqualTo("test-token");
        assertThat(cookie.isHttpOnly()).isTrue();
        assertThat(cookie.getSecure()).isTrue();
        assertThat(cookie.getPath()).isEqualTo("/api/auth");
        assertThat(cookie.getAttribute("SameSite")).isEqualTo("Lax");
    }

    @Test
    void secureIsFalseWhenConfigured() {
        AuthCookieService service = new AuthCookieService(insecureProps());
        MockHttpServletResponse response = new MockHttpServletResponse();

        service.setRefreshTokenCookie(response, "test-token");

        Cookie cookie = response.getCookie(AuthCookieService.REFRESH_TOKEN_COOKIE);
        assertThat(cookie).isNotNull();
        assertThat(cookie.getSecure()).isFalse();
        assertThat(cookie.isHttpOnly()).isTrue();
    }

    @Test
    void clearSessionCookiesOnlyClearsRefreshToken() {
        AuthCookieService service = new AuthCookieService(secureProps());
        MockHttpServletResponse response = new MockHttpServletResponse();

        service.clearSessionCookies(response);

        Cookie rtCookie = response.getCookie(AuthCookieService.REFRESH_TOKEN_COOKIE);
        assertThat(rtCookie).isNotNull();
        assertThat(rtCookie.getMaxAge()).isZero();

        // Trusted device cookie should NOT be cleared
        Cookie tdtCookie = response.getCookie(AuthCookieService.TRUSTED_DEVICE_COOKIE);
        assertThat(tdtCookie).isNull();
    }

    @Test
    void clearAllAuthCookiesClearsBoth() {
        AuthCookieService service = new AuthCookieService(secureProps());
        MockHttpServletResponse response = new MockHttpServletResponse();

        service.clearAllAuthCookies(response);

        Cookie rtCookie = response.getCookie(AuthCookieService.REFRESH_TOKEN_COOKIE);
        assertThat(rtCookie).isNotNull();
        assertThat(rtCookie.getMaxAge()).isZero();

        Cookie tdtCookie = response.getCookie(AuthCookieService.TRUSTED_DEVICE_COOKIE);
        assertThat(tdtCookie).isNotNull();
        assertThat(tdtCookie.getMaxAge()).isZero();
    }

    @Test
    void getRefreshTokenReadsFromRequest() {
        AuthCookieService service = new AuthCookieService(secureProps());
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setCookies(new Cookie(AuthCookieService.REFRESH_TOKEN_COOKIE, "my-rt"));

        String token = service.getRefreshToken(request);
        assertThat(token).isEqualTo("my-rt");
    }

    @Test
    void getRefreshTokenReturnsNullWhenMissing() {
        AuthCookieService service = new AuthCookieService(secureProps());
        MockHttpServletRequest request = new MockHttpServletRequest();

        String token = service.getRefreshToken(request);
        assertThat(token).isNull();
    }
}
