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
package ai.evacortex.nyravio.tool;

import ai.evacortex.nyravio.identity.TokenClaims;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class ResponseContextController {
    private final ResponseContextService contexts;

    ResponseContextController(ResponseContextService contexts) {
        this.contexts = contexts;
    }

    @GetMapping("/api/threads/{threadId}/messages/{messageId}/context")
    public ResponseEntity<ResponseContextService.Context> inspect(@PathVariable String threadId, @PathVariable String messageId,
                                           HttpServletRequest request) {
        var claims = (TokenClaims) request.getAttribute("tokenClaims");
        if (claims == null) return ResponseEntity.status(401).build();
        var tenant = claims.tenantId();
        var user = claims.subject();
        var context = contexts.resolve(tenant, user, threadId, messageId);
        if (context == null) return ResponseEntity.notFound().build();
        return ResponseEntity.ok().cacheControl(org.springframework.http.CacheControl.noStore()).body(context);
    }
}
