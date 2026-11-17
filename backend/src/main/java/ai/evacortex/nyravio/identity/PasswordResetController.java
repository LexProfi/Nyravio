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
import ai.evacortex.nyravio.error.TenantResolutionException;
import ai.evacortex.nyravio.tenant.TenantProperties;
import ai.evacortex.nyravio.tenant.TenantRepository;
import ai.evacortex.nyravio.tenant.TenantStatus;
import ai.evacortex.nyravio.notification.NotificationService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/auth/password-reset")
public class PasswordResetController {

    private static final Logger log = LoggerFactory.getLogger(PasswordResetController.class);

    private final PasswordResetService resetService;
    private final NotificationService notificationService;
    private final AuditService auditService;
    private final TenantProperties tenantProperties;
    private final TenantRepository tenantRepository;

    public PasswordResetController(PasswordResetService resetService,
                                    NotificationService notificationService,
                                    AuditService auditService,
                                   TenantProperties tenantProperties,
                                   TenantRepository tenantRepository) {
        this.resetService = resetService;
        this.notificationService = notificationService;
        this.auditService = auditService;
        this.tenantProperties = tenantProperties;
        this.tenantRepository = tenantRepository;
    }

    @PostMapping("/request")
    public ResponseEntity<Void> requestReset(
            @Valid @RequestBody PasswordResetRequestDto request,
            @RequestHeader(value = "X-Tenant-Id", required = false) String tenantHeader,
            HttpServletRequest httpRequest) {

        String tenantId = resolveTenant(tenantHeader);
        // Same 200 response regardless of email validity or SMTP availability
        // to prevent user enumeration and service-state disclosure.
        if (!notificationService.isAvailable()) {
            log.warn("Password reset requested but notification service is unavailable");
            return ResponseEntity.ok().build();
        }
        resetService.requestReset(request.email(), tenantId);

        auditService.record(AuditEntry.builder(tenantId, AuditAction.PASSWORD_RESET_REQUESTED,
                        AuditResourceType.USER)
                .sourceAddress(httpRequest.getRemoteAddr())
                .build());

        return ResponseEntity.ok().build();
    }

    @PostMapping("/confirm")
    public ResponseEntity<Void> confirmReset(
            @Valid @RequestBody PasswordResetConfirmDto request,
            @RequestHeader(value = "X-Tenant-Id", required = false) String tenantHeader,
            HttpServletRequest httpRequest) {

        String tenantId = resolveTenant(tenantHeader);

        try {
            resetService.confirmReset(request.token(), request.newPassword(), tenantId);

            auditService.record(AuditEntry.builder(tenantId, AuditAction.PASSWORD_RESET_CONFIRMED,
                            AuditResourceType.USER)
                    .sourceAddress(httpRequest.getRemoteAddr())
                    .build());
        } catch (InvalidResetTokenException e) {
            log.debug("Password reset confirm failed: {}", e.getMessage());
        }

        return ResponseEntity.ok().build();
    }

    private String resolveTenant(String tenantHeader) {
        if (tenantProperties.singleTenant()) {
            return tenantProperties.defaultId();
        }
        if (tenantHeader == null || tenantHeader.isBlank()) {
            throw new TenantResolutionException("Missing X-Tenant-Id header");
        }
        if (!TenantProperties.TENANT_ID_PATTERN.matcher(tenantHeader).matches()) {
            throw new TenantResolutionException("Invalid X-Tenant-Id format");
        }
        tenantRepository.findByIdAndStatus(tenantHeader, TenantStatus.ACTIVE)
                .orElseThrow(() -> new TenantResolutionException("Tenant not found or not active"));
        return tenantHeader;
    }
}
