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
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/user/trusted-devices")
public class TrustedDeviceController {

    private final TrustedDeviceService trustedDeviceService;
    private final AuditService auditService;

    public TrustedDeviceController(TrustedDeviceService trustedDeviceService,
                                   AuditService auditService) {
        this.trustedDeviceService = trustedDeviceService;
        this.auditService = auditService;
    }

    @GetMapping
    public ResponseEntity<List<TrustedDeviceResponse>> listDevices(HttpServletRequest request) {
        TokenClaims claims = requireClaims(request);
        if (claims == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }

        List<TrustedDeviceResponse> devices = trustedDeviceService.listDevices(claims.subject(), claims.tenantId());
        return ResponseEntity.ok(devices);
    }

    @DeleteMapping("/{deviceId}")
    @Transactional
    public ResponseEntity<Void> revokeDevice(@PathVariable String deviceId,
                                             HttpServletRequest request) {
        TokenClaims claims = requireClaims(request);
        if (claims == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }

        trustedDeviceService.revokeDevice(deviceId, claims.subject(), claims.tenantId());

        auditService.record(AuditEntry.builder(claims.tenantId(), AuditAction.DEVICE_REVOKED,
                        AuditResourceType.USER)
                .actorId(claims.subject())
                .resourceId(deviceId)
                .sourceAddress(request.getRemoteAddr())
                .build());

        return ResponseEntity.noContent().build();
    }

    @DeleteMapping
    @Transactional
    public ResponseEntity<Void> revokeAllDevices(HttpServletRequest request) {
        TokenClaims claims = requireClaims(request);
        if (claims == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }

        trustedDeviceService.revokeAllDevices(claims.subject(), claims.tenantId());

        auditService.record(AuditEntry.builder(claims.tenantId(), AuditAction.DEVICE_REVOKED,
                        AuditResourceType.USER)
                .actorId(claims.subject())
                .sourceAddress(request.getRemoteAddr())
                .details("{\"scope\":\"all\"}")
                .build());

        return ResponseEntity.noContent().build();
    }

    private static TokenClaims requireClaims(HttpServletRequest request) {
        return (TokenClaims) request.getAttribute("tokenClaims");
    }
}
