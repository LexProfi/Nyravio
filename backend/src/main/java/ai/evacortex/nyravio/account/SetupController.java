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
package ai.evacortex.nyravio.account;

import ai.evacortex.nyravio.identity.AuthCookieService;
import ai.evacortex.nyravio.identity.CsrfTokenService;
import ai.evacortex.nyravio.identity.LoginResponse;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import java.util.Map;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/setup")
@ConditionalOnProperty(name = "nyravio.tenant.single-tenant", havingValue = "true", matchIfMissing = true)
public class SetupController {

    private final SetupService setup;
    private final CsrfTokenService csrf;
    private final AuthCookieService cookies;

    SetupController(SetupService setup, CsrfTokenService csrf, AuthCookieService cookies) {
        this.setup = setup;
        this.csrf = csrf;
        this.cookies = cookies;
    }

    @GetMapping("/status")
    public ResponseEntity<?> status() {
        return ResponseEntity.ok(Map.of("setupRequired", setup.required()));
    }

    @PostMapping
    public ResponseEntity<?> setup(@Valid @RequestBody SetupRequest request,
                                   HttpServletRequest httpRequest,
                                   HttpServletResponse httpResponse) {
        var result = setup.register(request, httpRequest.getHeader("X-Setup-Token"),
                httpRequest.getHeader("User-Agent"), httpRequest.getRemoteAddr());
        if (result == SetupService.Rejection.FORBIDDEN) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).body(Map.of(
                    "status", 403,
                    "error", "Forbidden",
                    "message", "Setup wizard access is restricted to trusted network addresses. "
                            + "Configure nyravio.setup.network-allowlist to add permitted addresses, "
                            + "or set NYRAVIO_SETUP_TOKEN and send it as the X-Setup-Token header."));
        }

        if (result == SetupService.Rejection.COMPLETED) {
            return ResponseEntity.status(HttpStatus.CONFLICT).build();
        }
        if (result == SetupService.Rejection.CONCURRENT) {
            return ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of(
                    "status", 409, "error", "Conflict", "message", "Setup has already been completed."));
        }
        var created = (SetupService.Created) result;
        var tokens = created.tokens();
        var response = new LoginResponse(tokens.accessToken(), null, tokens.expiresIn(),
                created.userId(), created.displayName(), created.role().name(),
                null, null, csrf.generate(created.sessionId()));
        cookies.setRefreshTokenCookie(httpResponse, tokens.refreshToken());
        return ResponseEntity.status(HttpStatus.CREATED).body(response);
    }
}
