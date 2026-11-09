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
package ai.evacortex.nyravio.search;

import ai.evacortex.nyravio.identity.TokenClaims;
import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/search")
public class HybridSearchController {

    private final HybridSearchService searchService;
    private final HybridSearchProperties properties;

    HybridSearchController(HybridSearchService searchService,
                           HybridSearchProperties properties) {
        this.searchService = searchService;
        this.properties = properties;
    }

    @GetMapping("/conversations")
    public ResponseEntity<SearchResponse> searchConversations(
            @RequestParam("q") String query,
            @RequestParam(required = false, defaultValue = "0") int offset,
            @RequestParam(required = false, defaultValue = "0") int limit,
            @RequestParam(required = false) String projectId,
            HttpServletRequest request) {
        TokenClaims claims = requireClaims(request);
        if (claims == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }

        int effectiveOffset = Math.max(0, offset);
        int effectiveLimit = limit > 0 ? limit : properties.defaultApiPageSize();
        effectiveLimit = Math.min(effectiveLimit, properties.maxResultCount());
        int fetchLimit = Math.min(effectiveOffset + effectiveLimit, properties.maxResultCount());

        List<ConversationSearchResult> allResults = searchService.searchConversations(
                claims.tenantId(), claims.subject(),
                query, projectId, fetchLimit);

        // This is the count of retrieved candidates, not the global match count.
        int total = allResults.size();
        int fromIndex = Math.min(effectiveOffset, total);
        int toIndex = Math.min(effectiveOffset + effectiveLimit, total);
        List<ConversationSearchResult> page = allResults.subList(fromIndex, toIndex);

        return ResponseEntity.ok(new SearchResponse(
                page, total, effectiveOffset, effectiveLimit));
    }

    @GetMapping("/conversations/{threadId}/messages")
    public ResponseEntity<List<ThreadMessageMatch>> searchWithinThread(
            @PathVariable String threadId,
            @RequestParam("q") String query,
            @RequestParam(required = false, defaultValue = "0") int limit,
            HttpServletRequest request) {
        TokenClaims claims = requireClaims(request);
        if (claims == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }

        int effectiveLimit = limit > 0 ? limit : properties.defaultApiPageSize();
        List<ThreadMessageMatch> matches = searchService.searchWithinThread(
                claims.tenantId(), claims.subject(),
                threadId, query, effectiveLimit);

        return ResponseEntity.ok(matches);
    }

    private TokenClaims requireClaims(HttpServletRequest request) {
        return (TokenClaims) request.getAttribute("tokenClaims");
    }

    record SearchResponse(List<ConversationSearchResult> results,
                          int total, int offset, int limit) {}
}
