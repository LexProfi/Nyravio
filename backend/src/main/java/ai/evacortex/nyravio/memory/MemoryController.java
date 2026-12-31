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
    private final MemoryOperationPolicy operationPolicy;

    private final UnavailableMemories unavailable;

    public MemoryController(PersonalMemoryService memoryService, UnavailableMemories unavailable,
                            MemoryOperationPolicy operationPolicy) {
        this.memoryService = memoryService;
        this.unavailable = unavailable;
        this.operationPolicy = operationPolicy;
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
        MemoryOperationPolicy.PolicyDecision policy =
                operationPolicy.checkListView(claims.tenantId());
        if (!policy.allowed()) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).build();
        }
        Page<MemoryFactResponse> page = memoryService
                .listFacts(claims.tenantId(), claims.subject(), search, category, pageable)
                .map(MemoryFactResponse::from);
        return ResponseEntity.ok(page);
    }

    @PostMapping("/facts")
    public ResponseEntity<?> createFact(
            @Valid @RequestBody CreateMemoryFactRequest body,
            HttpServletRequest request) {
        TokenClaims claims = requireClaims(request);
        if (claims == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        MemoryOperationPolicy.PolicyDecision policy =
                operationPolicy.checkManualCreate(claims.tenantId());
        if (!policy.allowed()) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN)
                    .body(Map.of("error", policy.reason()));
        }

        StoreFactCommand command = new StoreFactCommand.UserDirect(
                claims.tenantId(), claims.subject(),
                body.content(), body.category(),
                body.projectId(), null, body.singleValueKey(), body.persistentPreference());
        MemoryOperationResult result = memoryService.storeFact(command);

        return switch (result) {
            case MemoryOperationResult.Stored stored ->
                    ResponseEntity.status(HttpStatus.CREATED)
                            .body(MemoryFactResponse.from(stored.fact()));
            case MemoryOperationResult.NoChange nc -> {
                if (nc.existingFact() != null) {
                    yield ResponseEntity.ok(MemoryFactResponse.from(nc.existingFact()));
                }
                yield ResponseEntity.ok(Map.of("status", "no_change",
                        "message", "Duplicate fact already exists"));
            }
            case MemoryOperationResult.QuotaExceeded qe ->
                    ResponseEntity.status(HttpStatus.CONFLICT)
                            .body(Map.of("error", "quota_exceeded",
                                    "current", qe.current(), "max", qe.max()));
            case MemoryOperationResult.InvalidInput ii ->
                    ResponseEntity.badRequest()
                            .body(Map.of("error", ii.reason()));
            default ->
                    ResponseEntity.badRequest().build();
        };
    }

    @PutMapping("/facts/{factId}")
    public ResponseEntity<?> updateFact(
            @PathVariable String factId,
            @Valid @RequestBody UpdateMemoryFactRequest body,
            HttpServletRequest request) {
        TokenClaims claims = requireClaims(request);
        if (claims == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        MemoryOperationPolicy.PolicyDecision policy =
                operationPolicy.checkManualEdit(claims.tenantId());
        if (!policy.allowed()) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN)
                    .body(Map.of("error", policy.reason()));
        }

        if (body.version() == null) {
            return ResponseEntity.badRequest()
                    .body(Map.of("error", "version_required"));
        }

        MemoryOperationResult result = memoryService.updateFact(
                claims.tenantId(), claims.subject(),
                factId, body.content(), body.category(),
                body.version(), body.persistentPreference(), body.singleValueKey());

        return switch (result) {
            case MemoryOperationResult.Edited edited ->
                    ResponseEntity.ok(MemoryFactResponse.from(edited.fact()));
            case MemoryOperationResult.NoChange nc -> {
                if (nc.existingFact() != null) {
                    yield ResponseEntity.ok(MemoryFactResponse.from(nc.existingFact()));
                }
                yield ResponseEntity.ok(Map.of("status", "no_change"));
            }
            case MemoryOperationResult.NotFound nf ->
                    ResponseEntity.notFound().build();
            case MemoryOperationResult.VersionConflict vc ->
                    ResponseEntity.status(HttpStatus.CONFLICT)
                            .body(Map.of("error", "version_conflict",
                                    "currentVersion", vc.currentVersion()));
            case MemoryOperationResult.InvalidInput ii ->
                    ResponseEntity.badRequest()
                            .body(Map.of("error", ii.reason()));
            default ->
                    ResponseEntity.badRequest().build();
        };
    }

    @DeleteMapping("/facts/{factId}")
    public ResponseEntity<?> forgetFact(
            @PathVariable String factId,
            @RequestParam(required = false) Integer version,
            HttpServletRequest request) {
        TokenClaims claims = requireClaims(request);
        if (claims == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        MemoryOperationPolicy.PolicyDecision policy =
                operationPolicy.checkManualForget(claims.tenantId());
        if (!policy.allowed()) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN)
                    .body(Map.of("error", policy.reason()));
        }

        if (version == null) {
            return ResponseEntity.badRequest()
                    .body(Map.of("error", "version_required"));
        }

        MemoryOperationResult result = memoryService.forgetById(
                claims.tenantId(), claims.subject(), factId, version);

        return switch (result) {
            case MemoryOperationResult.Forgotten f ->
                    ResponseEntity.noContent().build();
            case MemoryOperationResult.AlreadyForgotten af ->
                    ResponseEntity.noContent().build();
            case MemoryOperationResult.NotFound nf ->
                    ResponseEntity.notFound().build();
            case MemoryOperationResult.VersionConflict vc ->
                    ResponseEntity.status(HttpStatus.CONFLICT)
                            .body(Map.of("error", "version_conflict",
                                    "currentVersion", vc.currentVersion()));
            default ->
                    ResponseEntity.badRequest().build();
        };
    }

    @PostMapping("/facts/batch-forget")
    public ResponseEntity<?> batchForget(
            @RequestBody @jakarta.validation.constraints.Size(max = 500) List<String> factIds,
            HttpServletRequest request) {
        TokenClaims claims = requireClaims(request);
        if (claims == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        MemoryOperationPolicy.PolicyDecision policy =
                operationPolicy.checkManualForget(claims.tenantId());
        if (!policy.allowed()) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN)
                    .body(Map.of("error", policy.reason()));
        }

        MemoryOperationResult result = memoryService.batchForget(
                claims.tenantId(), claims.subject(), factIds);
        int count = result instanceof MemoryOperationResult.BatchForgetResult bfr
                ? bfr.count() : 0;
        return ResponseEntity.ok(Map.of("forgotten", count));
    }

    @GetMapping("/stats")
    public ResponseEntity<?> getStats(HttpServletRequest request) {
        TokenClaims claims = requireClaims(request);
        if (claims == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        MemoryOperationPolicy.PolicyDecision policy =
                operationPolicy.checkListView(claims.tenantId());
        if (!policy.allowed()) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN)
                    .body(Map.of("error", policy.reason()));
        }
        MemoryStatsResponse stats = memoryService.getStats(
                claims.tenantId(), claims.subject());
        return ResponseEntity.ok(stats);
    }

    @GetMapping("/export")
    public ResponseEntity<?> exportFacts(HttpServletRequest request) {
        TokenClaims claims = requireClaims(request);
        if (claims == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        MemoryOperationPolicy.PolicyDecision policy =
                operationPolicy.checkExport(claims.tenantId());
        if (!policy.allowed()) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN)
                    .body(Map.of("error", policy.reason()));
        }
        MemoryExportResponse export = memoryService.exportFacts(
                claims.tenantId(), claims.subject());
        return ResponseEntity.ok(export);
    }

    @PostMapping("/import")
    public ResponseEntity<?> importFacts(
            @RequestBody MemoryImportRequest body,
            HttpServletRequest request) {
        TokenClaims claims = requireClaims(request);
        if (claims == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        MemoryOperationPolicy.PolicyDecision policy =
                operationPolicy.checkImport(claims.tenantId());
        if (!policy.allowed()) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN)
                    .body(Map.of("error", policy.reason()));
        }
        MemoryImportResponse result = memoryService.importFacts(
                claims.tenantId(), claims.subject(), body);
        return ResponseEntity.ok(result);
    }

    @GetMapping("/corrections")
    public ResponseEntity<?> listCorrections(
            Pageable pageable,
            HttpServletRequest request) {
        TokenClaims claims = requireClaims(request);
        if (claims == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        MemoryOperationPolicy.PolicyDecision policy =
                operationPolicy.checkListView(claims.tenantId());
        if (!policy.allowed()) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN)
                    .body(Map.of("error", policy.reason()));
        }
        Page<FactCorrectionResponse> page = memoryService
                .listCorrections(claims.tenantId(), claims.subject(), pageable)
                .map(FactCorrectionResponse::from);
        return ResponseEntity.ok(page);
    }

    @GetMapping("/facts/{factId}/corrections")
    public ResponseEntity<?> listCorrectionsForFact(
            @PathVariable String factId,
            HttpServletRequest request) {
        TokenClaims claims = requireClaims(request);
        if (claims == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        MemoryOperationPolicy.PolicyDecision policy =
                operationPolicy.checkListView(claims.tenantId());
        if (!policy.allowed()) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN)
                    .body(Map.of("error", policy.reason()));
        }
        List<FactCorrectionResponse> corrections = memoryService
                .listCorrectionsForFact(claims.tenantId(), claims.subject(), factId)
                .stream()
                .map(FactCorrectionResponse::from)
                .toList();
        return ResponseEntity.ok(corrections);
    }

    private TokenClaims requireClaims(HttpServletRequest request) {
        return (TokenClaims) request.getAttribute("tokenClaims");
    }

    @GetMapping("/facts/unavailable")
    public ResponseEntity<?> unavailable(HttpServletRequest request) {
        TokenClaims claims = requireClaims(request);
        if (claims == null) return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        var policy = operationPolicy.checkListView(claims.tenantId());
        if (!policy.allowed()) return ResponseEntity.status(HttpStatus.FORBIDDEN).build();
        return ResponseEntity.ok().cacheControl(org.springframework.http.CacheControl.noStore())
                .body(unavailable.review(claims.tenantId(), claims.subject()));
    }

    public record Confirmation(@jakarta.validation.constraints.NotBlank
                               @jakarta.validation.constraints.Size(max = 128) String confirmation) {}

    @PostMapping("/facts/unavailable/forget")
    public ResponseEntity<?> forgetUnavailable(@Valid @RequestBody Confirmation body, HttpServletRequest request) {
        TokenClaims claims = requireClaims(request);
        if (claims == null) return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        return ResponseEntity.ok(Map.of("forgotten", unavailable.forget(
                claims.tenantId(), claims.subject(), body.confirmation())));
    }
}
