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
import jakarta.validation.Valid;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/projects/{projectId}/corpus-bindings")
public class CorpusBindingController {

    private final CorpusService corpusService;

    public CorpusBindingController(CorpusService corpusService) {
        this.corpusService = corpusService;
    }

    @PostMapping
    public ResponseEntity<CorpusBindingResponse> createBinding(
            @PathVariable String projectId,
            @Valid @RequestBody CreateBindingRequest body,
            HttpServletRequest request) {
        TokenClaims claims = requireClaims(request);
        if (claims == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        CorpusBinding binding = corpusService.createBinding(
                claims.tenantId(), claims.subject(), claims.role(),
                projectId, body.corpusId());
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(CorpusBindingResponse.from(binding));
    }

    @PostMapping("/{corpusId}/project-use")
    public ResponseEntity<Void> allowUse(@PathVariable String projectId, @PathVariable String corpusId,
                                          HttpServletRequest request) {
        return changeUse(projectId, corpusId, request, true);
    }

    @DeleteMapping("/{corpusId}/project-use")
    public ResponseEntity<Void> withdrawUse(@PathVariable String projectId, @PathVariable String corpusId,
                                             HttpServletRequest request) {
        return changeUse(projectId, corpusId, request, false);
    }

    private ResponseEntity<Void> changeUse(String projectId, String corpusId, HttpServletRequest request,
                                            boolean allow) {
        TokenClaims claims = requireClaims(request);
        if (claims == null) return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        corpusService.setProjectUse(claims.tenantId(), claims.subject(), projectId, corpusId, allow);
        return ResponseEntity.noContent().build();
    }

    @DeleteMapping("/{corpusId}")
    public ResponseEntity<Void> deleteBinding(
            @PathVariable String projectId,
            @PathVariable String corpusId,
            HttpServletRequest request) {
        TokenClaims claims = requireClaims(request);
        if (claims == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        corpusService.deleteBinding(
                claims.tenantId(), claims.subject(), claims.role(),
                projectId, corpusId);
        return ResponseEntity.noContent().build();
    }

    @GetMapping
    public ResponseEntity<List<CorpusBindingResponse>> listBindings(
            @PathVariable String projectId,
            HttpServletRequest request) {
        TokenClaims claims = requireClaims(request);
        if (claims == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        List<CorpusBindingResponse> bindings = corpusService.listBindings(
                claims.tenantId(), claims.subject(), claims.role(), projectId);
        return ResponseEntity.ok(bindings);
    }

    private static TokenClaims requireClaims(HttpServletRequest request) {
        return (TokenClaims) request.getAttribute("tokenClaims");
    }
}
