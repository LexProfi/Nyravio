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
import ai.evacortex.nyravio.llm.ToolNameRouter;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.authentication.InsufficientAuthenticationException;
import java.util.List;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/user/tool-trust")
public class ToolTrustController {

    private final ToolTrustService trustService;
    private final PersonalToolRegistry personalRegistry;

    @Autowired
    public ToolTrustController(ToolTrustService trustService,
                               PersonalToolRegistry personalRegistry) {
        this.trustService = trustService;
        this.personalRegistry = personalRegistry;
    }

    public ToolTrustController(ToolTrustService trustService) {
        this(trustService, null);
    }

    @GetMapping
    public ResponseEntity<List<ToolTrustPreferenceResponse>> list(
            HttpServletRequest request) {
        TokenClaims claims = requireClaims(request);
        List<ToolTrustPreferenceResponse> prefs =
                trustService.listPreferences(
                        claims.tenantId(), claims.subject())
                        .stream()
                        .map(ToolTrustPreferenceResponse::from)
                        .toList();
        return ResponseEntity.ok(prefs);
    }

    public record Policy(TrustLevel ceiling, List<String> temporaryTools, Long refreshAfterMs) {}

    @GetMapping("/policy")
    public Policy policy(HttpServletRequest request) {
        var claims = requireClaims(request);
        var tools = trustService.temporaryTools(claims.tenantId(), claims.subject());
        Long refresh = tools.stream().map(ToolTrustService.TemporaryTool::expiresAt)
                .min(java.time.Instant::compareTo)
                .map(expiry -> Math.max(1L, expiry.toEpochMilli() - System.currentTimeMillis()))
                .orElse(null);
        return new Policy(trustService.ceiling(),
                tools.stream().map(ToolTrustService.TemporaryTool::name).toList(), refresh);
    }

    @PutMapping("/{qualifiedToolName}")
    public ResponseEntity<Void> setTrust(
            @PathVariable String qualifiedToolName,
            @RequestBody TrustLevelRequest body,
            HttpServletRequest request) {
        TokenClaims claims = requireClaims(request);
        if (!PersonalToolRegistry.isPersonalTool(qualifiedToolName)
                || personalRegistry == null) {
            throw new IllegalArgumentException("Trust can only be granted to active personal MCP tools");
        }
        if (body.trustLevel() != TrustLevel.ALWAYS) {
            throw new IllegalArgumentException(
                    "Only Always can be saved as a preference");
        }
        ToolNameRouter.ParsedName parsed = ToolNameRouter.parse(qualifiedToolName);
        String name = PersonalToolRegistry.extractServerName(parsed.serverPrefix());
        if (!personalRegistry.isDiscoveredTool(
                claims.tenantId(), claims.subject(), name, parsed.localName())) {
            throw new IllegalArgumentException(
                    "Tool is not present in the authorized MCP discovery");
        }
        String fingerprint = personalRegistry.fingerprint(
                claims.tenantId(), claims.subject(), name)
                .orElseThrow(() -> new IllegalArgumentException(
                        "Personal MCP server is not accessible"));
        trustService.grantPersistentTrust(
                claims.tenantId(), claims.subject(),
                qualifiedToolName, body.trustLevel(), fingerprint);
        return ResponseEntity.noContent().build();
    }

    @DeleteMapping("/{qualifiedToolName}")
    public ResponseEntity<Void> revokeTrust(
            @PathVariable String qualifiedToolName,
            HttpServletRequest request) {
        TokenClaims claims = requireClaims(request);
        trustService.revokeTrust(
                claims.tenantId(), claims.subject(),
                qualifiedToolName);
        return ResponseEntity.noContent().build();
    }

    @DeleteMapping
    public ResponseEntity<Void> revokeAll(
            HttpServletRequest request) {
        TokenClaims claims = requireClaims(request);
        trustService.revokeAll(
                claims.tenantId(), claims.subject());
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
