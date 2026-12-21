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
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/auth")
public class AuthController {

    private final LoginService loginService;
    private final SessionAuthenticationService sessions;
    private final AuthRateLimiter authRateLimiter;
    private final CsrfTokenService csrfTokenService;
    private final AuthCookieService authCookieService;

    AuthController(LoginService loginService, SessionAuthenticationService sessions,
                   AuthRateLimiter authRateLimiter, CsrfTokenService csrfTokenService,
                   AuthCookieService authCookieService) {
        this.loginService = loginService;
        this.sessions = sessions;
        this.authRateLimiter = authRateLimiter;
        this.csrfTokenService = csrfTokenService;
        this.authCookieService = authCookieService;
    }

    @PostMapping("/login")
    public ResponseEntity<?> login(
            @Valid @RequestBody LoginRequest request,
            @RequestHeader(value = "X-Tenant-Id", required = false) String tenantHeader,
            HttpServletRequest httpRequest,
            HttpServletResponse httpResponse) {

        String address = httpRequest.getRemoteAddr();
        authRateLimiter.checkRate(address);
        return respond(loginService.login(request, tenantHeader, authCookieService.getTrustedDeviceToken(httpRequest),
                httpRequest.getHeader("User-Agent"), address), httpResponse);
    }

    @PostMapping("/mfa/verify")
    public ResponseEntity<?> verifyMfa(
            @Valid @RequestBody MfaLoginRequest request,
            HttpServletRequest httpRequest,
            HttpServletResponse httpResponse) {

        String sourceAddress = httpRequest.getRemoteAddr();
        authRateLimiter.checkRate(sourceAddress);

        return respond(loginService.verifyMfa(request, httpRequest.getHeader("User-Agent"), sourceAddress),
                httpResponse);
    }

    @PostMapping("/refresh")
    public ResponseEntity<?> refresh(HttpServletRequest httpRequest, HttpServletResponse httpResponse) {
        // Origin validation and CSRF (X-Requested-With) are enforced by
        // CsrfValidationFilter for cookie-authenticated requests.
        return respond(sessions.refresh(authCookieService.getRefreshToken(httpRequest),
                httpRequest.getHeader("X-Expected-Session")), httpResponse);
    }

    private ResponseEntity<?> respond(SignInResult result, HttpServletResponse response) {
        return switch (result) {
            case SignInResult.Rejection rejection -> switch (rejection) {
                case INVALID_CREDENTIALS -> ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
                case SESSION_MISMATCH -> ResponseEntity.status(HttpStatus.CONFLICT).build();
                case SSO_REQUIRED -> ResponseEntity.status(HttpStatus.FORBIDDEN)
                        .body(Map.of("message", "Local login is disabled — use SSO to authenticate",
                                "ssoEndpoint", "/api/auth/sso/providers"));
            };
            case SignInResult.Challenge challenge -> ResponseEntity.ok(
                    new MfaChallengeResponse(true, challenge.pendingToken(), challenge.expiresIn()));
            case SignInResult.Granted session -> {
                var tokens = session.tokens();
                String avatar = session.avatarFileId() == null ? null : "/api/files/" + session.avatarFileId() + "/content";
                var body = new LoginResponse(tokens.accessToken(), null, tokens.expiresIn(), session.userId(),
                        session.displayName(), session.role().name(), avatar, null,
                        csrfTokenService.generate(session.sessionId()));
                authCookieService.setRefreshTokenCookie(response, tokens.refreshToken());
                if (session.trustedDeviceToken() != null) {
                    authCookieService.setTrustedDeviceCookie(response, session.trustedDeviceToken());
                }
                yield ResponseEntity.ok(body);
            }
        };
    }

    @GetMapping("/csrf")
    public ResponseEntity<Map<String, String>> csrfToken(HttpServletRequest request) {
        TokenClaims claims = (TokenClaims) request.getAttribute("tokenClaims");
        if (claims == null || claims.sessionId() == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        String token = csrfTokenService.generate(claims.sessionId());
        return ResponseEntity.ok(Map.of("csrfToken", token));
    }

    @PostMapping("/logout")
    public ResponseEntity<Void> logout(@RequestBody(required = false) LogoutRequest body,
                                       HttpServletRequest request, HttpServletResponse httpResponse) {
        TokenClaims bearerClaims = (TokenClaims) request.getAttribute("tokenClaims");
        var result = sessions.logout(body == null ? null : body.sessionId(), bearerClaims,
                authCookieService.getRefreshToken(request), request.getRemoteAddr());
        if (result == SessionAuthenticationService.LogoutResult.DENIED) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).build();
        }
        if (result == SessionAuthenticationService.LogoutResult.CLEAR_COOKIE) {
            authCookieService.clearSessionCookies(httpResponse);
        }
        return ResponseEntity.noContent().build();
    }
}
