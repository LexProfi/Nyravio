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
package ai.evacortex.nyravio.toolserver;

import ai.evacortex.nyravio.identity.TokenClaims;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.authentication.InsufficientAuthenticationException;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/tool-approvals")
public class ToolApprovalController {

    private final ToolApprovalService approvalService;

    public ToolApprovalController(
            ToolApprovalService approvalService) {
        this.approvalService = approvalService;
    }

    @PostMapping("/{approvalId}")
    public ResponseEntity<Void> submitDecision(
            @PathVariable String approvalId,
            @RequestBody ApprovalDecisionRequest body,
            HttpServletRequest request) {

        TokenClaims claims = requireClaims(request);

        approvalService.submitDecision(
                approvalId, body, claims.subject(), claims.tenantId());

        return ResponseEntity.noContent().build();
    }

    private static TokenClaims requireClaims(
            HttpServletRequest request) {
        TokenClaims claims = (TokenClaims) request.getAttribute(
                "tokenClaims");
        if (claims == null) {
            throw new InsufficientAuthenticationException(
                    "Authentication required");
        }
        return claims;
    }
}
