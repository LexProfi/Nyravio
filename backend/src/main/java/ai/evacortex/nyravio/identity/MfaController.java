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

import ai.evacortex.nyravio.audit.AuditAction;
import ai.evacortex.nyravio.audit.AuditEntry;
import ai.evacortex.nyravio.audit.AuditResourceType;
import ai.evacortex.nyravio.audit.AuditService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * MFA enrollment and recovery code management endpoints.
 * All endpoints require an authenticated session (ACCESS token).
 */
@RestController
@RequestMapping("/api/mfa")
public class MfaController {

    private static final Logger log = LoggerFactory.getLogger(MfaController.class);

    private final MfaService mfaService;
    private final UserRepository userRepository;
    private final AuditService auditService;

    public MfaController(MfaService mfaService, UserRepository userRepository,
                         AuditService auditService) {
        this.mfaService = mfaService;
        this.userRepository = userRepository;
        this.auditService = auditService;
    }

    /** Starts MFA enrollment: generates TOTP secret and returns it with a QR code URI. */
    @PostMapping("/enroll")
    @Transactional
    public ResponseEntity<MfaEnrollResponse> enroll(HttpServletRequest request) {
        TokenClaims claims = requireClaims(request);
        if (claims == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }

        User user = userRepository.findById(claims.subject()).orElse(null);
        if (user == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }

        if (user.isMfaEnabled()) {
            return ResponseEntity.status(HttpStatus.CONFLICT).build();
        }

        MfaEnrollResponse response = mfaService.startEnrollment(user);
        log.info("MFA enrollment started (userId={})", user.getId());
        return ResponseEntity.ok(response);
    }

    /** Confirms enrollment by verifying the first TOTP code. Returns recovery codes on success. */
    @PostMapping("/enroll/verify")
    @Transactional
    public ResponseEntity<MfaRecoveryCodesResponse> verifyEnrollment(
            @Valid @RequestBody MfaVerifyRequest body, HttpServletRequest request) {
        TokenClaims claims = requireClaims(request);
        if (claims == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }

        User user = userRepository.findById(claims.subject()).orElse(null);
        if (user == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }

        List<String> codes = mfaService.confirmEnrollment(user, body.totpCode());
        if (codes == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }

        auditService.record(AuditEntry.builder(claims.tenantId(), AuditAction.MFA_ENROLLED,
                        AuditResourceType.USER)
                .actorId(user.getId())
                .resourceId(user.getId())
                .sourceAddress(request.getRemoteAddr())
                .build());

        log.info("MFA enrollment confirmed (userId={})", user.getId());
        return ResponseEntity.ok(new MfaRecoveryCodesResponse(codes));
    }

    /** Regenerates recovery codes, invalidating all previous ones. */
    @PostMapping("/recovery-codes/regenerate")
    @Transactional
    public ResponseEntity<MfaRecoveryCodesResponse> regenerateRecoveryCodes(HttpServletRequest request) {
        TokenClaims claims = requireClaims(request);
        if (claims == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }

        User user = userRepository.findById(claims.subject()).orElse(null);
        if (user == null || !user.isMfaEnabled()) {
            return ResponseEntity.status(HttpStatus.BAD_REQUEST).build();
        }

        List<String> codes = mfaService.regenerateRecoveryCodes(user);

        auditService.record(AuditEntry.builder(claims.tenantId(), AuditAction.RECOVERY_CODES_REGENERATED,
                        AuditResourceType.USER)
                .actorId(user.getId())
                .resourceId(user.getId())
                .sourceAddress(request.getRemoteAddr())
                .build());

        log.info("Recovery codes regenerated (userId={})", user.getId());
        return ResponseEntity.ok(new MfaRecoveryCodesResponse(codes));
    }

    private static TokenClaims requireClaims(HttpServletRequest request) {
        return (TokenClaims) request.getAttribute("tokenClaims");
    }
}
