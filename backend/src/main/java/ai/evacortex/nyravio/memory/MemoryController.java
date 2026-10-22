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
package ai.evacortex.nyravio.memory;

import ai.evacortex.nyravio.identity.TokenClaims;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import java.util.List;
import java.util.Map;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.annotation.Transactional;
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
@RequestMapping("/api/memory")
public class MemoryController {

    private final PersonalMemoryService memoryService;

    public MemoryController(PersonalMemoryService memoryService) {
        this.memoryService = memoryService;
    }

    @GetMapping("/facts")
    public ResponseEntity<Page<MemoryFactResponse>> listFacts(
            @RequestParam(required = false) String search,
            @RequestParam(required = false) String category,
            Pageable pageable,
            HttpServletRequest request) {
        TokenClaims claims = requireClaims(request);
        if (claims == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        Page<MemoryFactResponse> page = memoryService
                .listFacts(claims.tenantId(), claims.subject(), search, category, pageable)
                .map(MemoryFactResponse::from);
        return ResponseEntity.ok(page);
    }

    @PostMapping("/facts")
    @Transactional
    public ResponseEntity<MemoryFactResponse> createFact(
            @Valid @RequestBody CreateMemoryFactRequest body,
            HttpServletRequest request) {
        TokenClaims claims = requireClaims(request);
        if (claims == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        UserFact fact = memoryService.storeFact(
                claims.tenantId(), claims.subject(),
                body.content(), body.category(),
                null, body.projectId(), null);
        if (fact == null) {
            return ResponseEntity.badRequest().build();
        }
        if (body.tags() != null && !body.tags().isEmpty()) {
            for (String tag : body.tags()) {
                memoryService.addTag(claims.tenantId(), claims.subject(), fact.getId(), tag);
            }
        }
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(MemoryFactResponse.from(fact));
    }

    @PutMapping("/facts/{factId}")
    public ResponseEntity<MemoryFactResponse> updateFact(
            @PathVariable String factId,
            @Valid @RequestBody UpdateMemoryFactRequest body,
            HttpServletRequest request) {
        TokenClaims claims = requireClaims(request);
        if (claims == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        UserFact fact = memoryService.updateFactWithTags(
                claims.tenantId(), claims.subject(),
                factId, body.content(), body.category(), body.tags());
        if (fact == null) {
            return ResponseEntity.notFound().build();
        }
        return ResponseEntity.ok(MemoryFactResponse.from(fact));
    }

    @DeleteMapping("/facts/{factId}")
    public ResponseEntity<Void> forgetFact(
            @PathVariable String factId,
            HttpServletRequest request) {
        TokenClaims claims = requireClaims(request);
        if (claims == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        boolean forgotten = memoryService.forgetById(
                claims.tenantId(), claims.subject(), factId);
        if (!forgotten) {
            return ResponseEntity.notFound().build();
        }
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/facts/batch-forget")
    public ResponseEntity<Map<String, Integer>> batchForget(
            @RequestBody List<String> factIds,
            HttpServletRequest request) {
        TokenClaims claims = requireClaims(request);
        if (claims == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        int count = memoryService.batchForget(
                claims.tenantId(), claims.subject(), factIds);
        return ResponseEntity.ok(Map.of("forgotten", count));
    }

    @GetMapping("/stats")
    public ResponseEntity<MemoryStatsResponse> getStats(HttpServletRequest request) {
        TokenClaims claims = requireClaims(request);
        if (claims == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        MemoryStatsResponse stats = memoryService.getStats(
                claims.tenantId(), claims.subject());
        return ResponseEntity.ok(stats);
    }

    // --- Tag operations ---

    @GetMapping("/tags")
    public ResponseEntity<List<MemoryStatsResponse.TagCount>> getTags(
            HttpServletRequest request) {
        TokenClaims claims = requireClaims(request);
        if (claims == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        return ResponseEntity.ok(
                memoryService.getUserTags(claims.tenantId(), claims.subject()));
    }

    @PostMapping("/facts/{factId}/tags")
    public ResponseEntity<MemoryFactResponse> addTag(
            @PathVariable String factId,
            @RequestBody Map<String, String> body,
            HttpServletRequest request) {
        TokenClaims claims = requireClaims(request);
        if (claims == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        String tag = body.get("tag");
        if (tag == null || tag.isBlank()) {
            return ResponseEntity.badRequest().build();
        }
        UserFact fact = memoryService.addTag(
                claims.tenantId(), claims.subject(), factId, tag);
        if (fact == null) {
            return ResponseEntity.notFound().build();
        }
        return ResponseEntity.ok(MemoryFactResponse.from(fact));
    }

    @DeleteMapping("/facts/{factId}/tags/{tag}")
    public ResponseEntity<MemoryFactResponse> removeTag(
            @PathVariable String factId,
            @PathVariable String tag,
            HttpServletRequest request) {
        TokenClaims claims = requireClaims(request);
        if (claims == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        UserFact fact = memoryService.removeTag(
                claims.tenantId(), claims.subject(), factId, tag);
        if (fact == null) {
            return ResponseEntity.notFound().build();
        }
        return ResponseEntity.ok(MemoryFactResponse.from(fact));
    }

    @PostMapping("/facts/bulk-add-tag")
    public ResponseEntity<Map<String, Integer>> bulkAddTag(
            @Valid @RequestBody BulkTagRequest body,
            HttpServletRequest request) {
        TokenClaims claims = requireClaims(request);
        if (claims == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        int count = memoryService.bulkAddTag(
                claims.tenantId(), claims.subject(),
                body.factIds(), body.tag());
        return ResponseEntity.ok(Map.of("updated", count));
    }

    @PostMapping("/facts/bulk-remove-tag")
    public ResponseEntity<Map<String, Integer>> bulkRemoveTag(
            @Valid @RequestBody BulkTagRequest body,
            HttpServletRequest request) {
        TokenClaims claims = requireClaims(request);
        if (claims == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        int count = memoryService.bulkRemoveTag(
                claims.tenantId(), claims.subject(),
                body.factIds(), body.tag());
        return ResponseEntity.ok(Map.of("updated", count));
    }

    @PutMapping("/tags/{oldTag}")
    public ResponseEntity<Map<String, Object>> renameTag(
            @PathVariable String oldTag,
            @RequestBody Map<String, String> body,
            HttpServletRequest request) {
        TokenClaims claims = requireClaims(request);
        if (claims == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        String newTag = body.get("newTag");
        if (newTag == null || newTag.isBlank()) {
            return ResponseEntity.badRequest().build();
        }
        int count = memoryService.renameTag(
                claims.tenantId(), claims.subject(), oldTag, newTag);
        return ResponseEntity.ok(Map.of("renamed", oldTag, "to", newTag, "updated", count));
    }

    @DeleteMapping("/tags/{tag}")
    public ResponseEntity<Map<String, Integer>> deleteTag(
            @PathVariable String tag,
            HttpServletRequest request) {
        TokenClaims claims = requireClaims(request);
        if (claims == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        int count = memoryService.deleteTag(
                claims.tenantId(), claims.subject(), tag);
        return ResponseEntity.ok(Map.of("updated", count));
    }

    // --- Import / Export ---

    @GetMapping("/export")
    public ResponseEntity<MemoryExportResponse> exportFacts(HttpServletRequest request) {
        TokenClaims claims = requireClaims(request);
        if (claims == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        MemoryExportResponse export = memoryService.exportFacts(
                claims.tenantId(), claims.subject());
        return ResponseEntity.ok(export);
    }

    @PostMapping("/import")
    public ResponseEntity<MemoryImportResponse> importFacts(
            @RequestBody MemoryImportRequest body,
            HttpServletRequest request) {
        TokenClaims claims = requireClaims(request);
        if (claims == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        MemoryImportResponse result = memoryService.importFacts(
                claims.tenantId(), claims.subject(), body);
        return ResponseEntity.ok(result);
    }

    private TokenClaims requireClaims(HttpServletRequest request) {
        return (TokenClaims) request.getAttribute("tokenClaims");
    }
}
