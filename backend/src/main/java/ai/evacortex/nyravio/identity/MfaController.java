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
import jakarta.validation.Valid;
import java.util.function.Function;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/mfa")
public class MfaController {

    private final MfaEnrollmentService enrollment;

    MfaController(MfaEnrollmentService enrollment) {
        this.enrollment = enrollment;
    }

    @PostMapping("/enroll")
    public ResponseEntity<MfaEnrollResponse> enroll(HttpServletRequest request) {
        if (!(request.getAttribute("tokenClaims") instanceof TokenClaims claims)) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        return respond(enrollment.enroll(claims), Function.identity());
    }

    @PostMapping("/enroll/verify")
    public ResponseEntity<MfaRecoveryCodesResponse> verifyEnrollment(
            @Valid @RequestBody MfaVerifyRequest body, HttpServletRequest request) {
        if (!(request.getAttribute("tokenClaims") instanceof TokenClaims claims)) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        return respond(enrollment.verifyEnrollment(claims, body.totpCode(), request.getRemoteAddr()),
                MfaRecoveryCodesResponse::new);
    }

    @PostMapping("/recovery-codes/regenerate")
    public ResponseEntity<MfaRecoveryCodesResponse> regenerateRecoveryCodes(HttpServletRequest request) {
        if (!(request.getAttribute("tokenClaims") instanceof TokenClaims claims)) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        return respond(enrollment.regenerateRecoveryCodes(claims, request.getRemoteAddr()),
                MfaRecoveryCodesResponse::new);
    }

    private static <T, R> ResponseEntity<R> respond(MfaEnrollmentService.Result<T> result, Function<T, R> body) {
        return switch (result.status()) {
            case SUCCESS -> ResponseEntity.ok(body.apply(result.value()));
            case UNAUTHORIZED -> ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
            case ALREADY_ENROLLED -> ResponseEntity.status(HttpStatus.CONFLICT).build();
            case NOT_ENROLLED -> ResponseEntity.badRequest().build();
        };
    }
}
