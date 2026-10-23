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
package ai.evacortex.nyravio.prompt;

import ai.evacortex.nyravio.identity.TokenClaims;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import java.util.List;
import java.util.Map;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/prompts")
public class PromptLibraryController {

    private final PromptLibraryService service;

    public PromptLibraryController(PromptLibraryService service) {
        this.service = service;
    }

    @GetMapping
    public ResponseEntity<Page<PromptResponse>> listPrompts(
            @RequestParam(required = false) String search,
            @RequestParam(required = false) String category,
            Pageable pageable,
            HttpServletRequest request) {
        TokenClaims claims = requireClaims(request);
        if (claims == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        Page<PromptResponse> page = service
                .listAccessiblePrompts(claims.tenantId(), claims.subject(), search, category, pageable)
                .map(p -> PromptResponse.from(p, service.parseVariables(p.getVariables())));
        return ResponseEntity.ok(page);
    }

    @GetMapping("/{promptId}")
    public ResponseEntity<PromptResponse> getPrompt(
            @PathVariable String promptId,
            HttpServletRequest request) {
        TokenClaims claims = requireClaims(request);
        if (claims == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        PromptTemplate prompt = service.getPrompt(claims.tenantId(), claims.subject(), promptId);
        if (prompt == null) {
            return ResponseEntity.notFound().build();
        }
        return ResponseEntity.ok(PromptResponse.from(prompt, service.parseVariables(prompt.getVariables())));
    }

    @PostMapping
    public ResponseEntity<PromptResponse> createPrompt(
            @Valid @RequestBody CreatePromptRequest body,
            HttpServletRequest request) {
        TokenClaims claims = requireClaims(request);
        if (claims == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        PromptTemplate prompt = service.createPrompt(claims.tenantId(), claims.subject(), body);
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(PromptResponse.from(prompt, service.parseVariables(prompt.getVariables())));
    }

    @PutMapping("/{promptId}")
    public ResponseEntity<PromptResponse> updatePrompt(
            @PathVariable String promptId,
            @Valid @RequestBody UpdatePromptRequest body,
            HttpServletRequest request) {
        TokenClaims claims = requireClaims(request);
        if (claims == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        PromptTemplate prompt = service.updatePrompt(
                claims.tenantId(), claims.subject(), promptId, body);
        if (prompt == null) {
            return ResponseEntity.notFound().build();
        }
        return ResponseEntity.ok(PromptResponse.from(prompt, service.parseVariables(prompt.getVariables())));
    }

    @DeleteMapping("/{promptId}")
    public ResponseEntity<Void> deletePrompt(
            @PathVariable String promptId,
            HttpServletRequest request) {
        TokenClaims claims = requireClaims(request);
        if (claims == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        boolean deleted = service.deletePrompt(claims.tenantId(), claims.subject(), promptId);
        if (!deleted) {
            return ResponseEntity.notFound().build();
        }
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/{promptId}/duplicate")
    public ResponseEntity<PromptResponse> duplicatePrompt(
            @PathVariable String promptId,
            HttpServletRequest request) {
        TokenClaims claims = requireClaims(request);
        if (claims == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        PromptTemplate copy = service.duplicatePrompt(
                claims.tenantId(), claims.subject(), promptId);
        if (copy == null) {
            return ResponseEntity.notFound().build();
        }
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(PromptResponse.from(copy, service.parseVariables(copy.getVariables())));
    }

    @GetMapping("/categories")
    public ResponseEntity<List<String>> listCategories(HttpServletRequest request) {
        TokenClaims claims = requireClaims(request);
        if (claims == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        return ResponseEntity.ok(service.listCategories(claims.tenantId(), claims.subject()));
    }

    @GetMapping("/featured")
    public ResponseEntity<List<PromptResponse>> listFeatured(HttpServletRequest request) {
        TokenClaims claims = requireClaims(request);
        if (claims == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        List<PromptResponse> featured = service.listFeatured(claims.tenantId()).stream()
                .map(p -> PromptResponse.from(p, service.parseVariables(p.getVariables())))
                .toList();
        return ResponseEntity.ok(featured);
    }

    @PutMapping("/{promptId}/featured")
    public ResponseEntity<Map<String, Boolean>> setFeatured(
            @PathVariable String promptId,
            @RequestBody Map<String, Boolean> body,
            HttpServletRequest request) {
        TokenClaims claims = requireClaims(request);
        if (claims == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        Boolean featured = body.get("featured");
        if (featured == null) {
            return ResponseEntity.badRequest().build();
        }
        boolean result = service.setFeatured(
                claims.tenantId(), claims.subject(), claims.role(), promptId, featured);
        if (!result) {
            return ResponseEntity.notFound().build();
        }
        return ResponseEntity.ok(Map.of("featured", featured));
    }

    private TokenClaims requireClaims(HttpServletRequest request) {
        return (TokenClaims) request.getAttribute("tokenClaims");
    }
}
