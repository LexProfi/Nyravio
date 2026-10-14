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
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

@Service
public class ReauthService {

    private static final Logger log = LoggerFactory.getLogger(ReauthService.class);

    private final MfaService mfaService;
    private final AuditService auditService;

    public ReauthService(MfaService mfaService, AuditService auditService) {
        this.mfaService = mfaService;
        this.auditService = auditService;
    }

    public void verifyReauth(User user, String tenantId, String totpCode, String recoveryCode,
                             String sourceAddress) {
        if (!user.isMfaEnabled()) {
            return;
        }

        boolean verified = false;

        if (totpCode != null && !totpCode.isBlank()) {
            verified = mfaService.verifyTotp(user, totpCode);
        } else if (recoveryCode != null && !recoveryCode.isBlank()) {
            verified = mfaService.verifyRecoveryCode(user, recoveryCode);
        }

        if (!verified) {
            auditService.record(AuditEntry.builder(tenantId, AuditAction.REAUTH_FAILED,
                            AuditResourceType.USER)
                    .actorId(user.getId())
                    .resourceId(user.getId())
                    .sourceAddress(sourceAddress)
                    .build());
            log.debug("Re-authentication failed (userId={})", user.getId());
            throw new ReauthRequiredException();
        }
    }
}
