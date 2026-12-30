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
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/tool-approvals")
public class ToolApprovalController {

    private final ToolApprovalService approvalService;

    private final ai.evacortex.nyravio.chat.ThreadService threads;

    public ToolApprovalController(ToolApprovalService approvalService,
                                  ai.evacortex.nyravio.chat.ThreadService threads) {
        this.threads = threads;
        this.approvalService = approvalService;
    }

    @GetMapping("/{approvalId}/threads/{threadId}")
    public ResponseEntity<ToolApprovalService.Prompt> prompt(@PathVariable String approvalId,
            @PathVariable String threadId, HttpServletRequest request) {
        var claims = requireClaims(request);
        var thread = threads.getThread(threadId, claims.tenantId(), claims.subject());
        if (thread.isArchived() || !threads.canAccessProject(thread)) return ResponseEntity.notFound().build();
        return approvalService.prompt(approvalId, claims.tenantId(), claims.subject(), threadId)
                .map(prompt -> ResponseEntity.ok().cacheControl(org.springframework.http.CacheControl.noStore()).body(prompt))
                .orElseGet(() -> ResponseEntity.noContent().build());
    }

    @GetMapping("/{approvalId}")
    public ToolApprovalService.Status status(@PathVariable String approvalId, HttpServletRequest request) {
        var claims = requireClaims(request);
        return approvalService.status(approvalId, claims.tenantId(), claims.subject());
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
