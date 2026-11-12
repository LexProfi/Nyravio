/*
 * Nyravio — Open-Source AI Workspace
 * Copyright (c) 2026 Aleksandr Listopad. Developed by EvaCortex Lab.
 * SPDX-License-Identifier: Apache-2.0
 */
package ai.evacortex.nyravio.toolserver;

import ai.evacortex.nyravio.identity.TokenClaims;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.InsufficientAuthenticationException;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * A short-lived PKCE state authenticates the public callback; OAuth code and
 * access tokens never enter the frontend or its URL query parameters.
 */
@RestController
@RequestMapping("/api")
public class McpOAuthController {
    private final McpOAuthService oauth;

    public McpOAuthController(McpOAuthService oauth) {
        this.oauth = oauth;
    }

    @PostMapping("/user/mcp-oauth/{connectionId}/start")
    public McpOAuthService.StartResponse start(
            @PathVariable String connectionId, HttpServletRequest request) {
        TokenClaims claims = (TokenClaims) request.getAttribute("tokenClaims");
        if (claims == null) {
            throw new InsufficientAuthenticationException("Authentication required");
        }
        return oauth.begin(claims.tenantId(), claims.subject(), connectionId);
    }

    @GetMapping(value = "/mcp-oauth/callback", produces = MediaType.TEXT_PLAIN_VALUE)
    public ResponseEntity<String> callback(
            @RequestParam String code, @RequestParam String state,
            @RequestParam(required = false) String iss) {
        oauth.finish(code, state, iss);
        return ResponseEntity.ok()
                .header("Cache-Control", "no-store")
                .header("Referrer-Policy", "no-referrer")
                .body("MCP authorization completed. You may close this window.");
    }
}
