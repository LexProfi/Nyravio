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
package ai.evacortex.nyravio.corpus;

import ai.evacortex.nyravio.identity.TokenClaims;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class DocumentCitationController {
    private final DocumentCitationService citations;

    DocumentCitationController(DocumentCitationService citations) {
        this.citations = citations;
    }

    @GetMapping(DocumentCitationService.PATH + "{token}")
    public ResponseEntity<?> open(@PathVariable String token, HttpServletRequest request) {
        if (!(request.getAttribute("tokenClaims") instanceof TokenClaims claims)) {
            return ResponseEntity.status(401).build();
        }
        return citations.open(token, claims.tenantId(), claims.subject())
                .<ResponseEntity<?>>map(excerpt -> ResponseEntity.ok()
                        .header("Cache-Control", "no-store").body(excerpt))
                .orElseGet(() -> ResponseEntity.notFound().build());
    }
}
