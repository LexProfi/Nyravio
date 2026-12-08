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
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.RestController;

@Validated
@RestController
@RequestMapping("/api/memory")
public class MemoryController {

    private final PersonalMemoryService memoryService;
    private final MemoryOperationPolicy operationPolicy;
    private final MemoryOperationTokenService tokenService;

    public MemoryController(PersonalMemoryService memoryService,
                            MemoryOperationPolicy operationPolicy,
                            MemoryOperationTokenService tokenService) {
        this.memoryService = memoryService;
        this.operationPolicy = operationPolicy;
        this.tokenService = tokenService;
    }

    /**
     * Issues a server-signed operation token for idempotent mutation requests.
     * The token binds to the requesting tenant, user and command type.
     */
    @PostMapping("/operation-token")
    public ResponseEntity<Map<String, String>> issueOperationToken(
            @RequestBody Map<String, String> body,
            HttpServletRequest request) {
        TokenClaims claims = requireClaims(request);
        if (claims == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        String commandType = body != null ? body.get("commandType") : null;
        if (commandType == null || commandType.isBlank()) {
            return ResponseEntity.badRequest().build();
        }
        String token = tokenService.issueToken(
                claims.tenantId(), claims.subject(), commandType);
        return ResponseEntity.ok(Map.of("token", token));
    }

    @GetMapping("/facts")
    public ResponseEntity<Page<MemoryFactResponse>> listFacts(
            @RequestParam(required = false) String search,
            @RequestParam(required = false) String category,
            @RequestParam(required = false) String scope,
            @RequestParam(required = false) String sourceType,
            Pageable pageable,
            HttpServletRequest request) {
        TokenClaims claims = requireClaims(request);
        if (claims == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        MemoryOperationPolicy.PolicyResult policy =
                operationPolicy.checkListView(claims.tenantId());
        if (!policy.allowed()) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).build();
        }
        Page<MemoryFactResponse> page = memoryService
                .listFacts(claims.tenantId(), claims.subject(),
                        search, category, scope, sourceType, pageable)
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
        if (body.operationToken() == null || body.operationToken().isBlank()) {
            return ResponseEntity.badRequest().build();
        }
        MemoryOperationResult result = memoryService.storeFact(
                new StoreFactCommand.UserDirect(
                        claims.tenantId(), claims.subject(),
                        body.content(), body.category(),
                        body.projectId()),
                body.operationToken());
        return switch (result) {
            case MemoryOperationResult.Stored s ->
                    ResponseEntity.status(HttpStatus.CREATED)
                            .body(MemoryFactResponse.from(s.fact()));
            case MemoryOperationResult.AlreadyApplied a ->
                    a.existing() != null
                            ? ResponseEntity.ok(MemoryFactResponse.from(a.existing()))
                            : ResponseEntity.ok().build();
            case MemoryOperationResult.QuotaExceeded ignored ->
                    ResponseEntity.unprocessableEntity().build();
            case MemoryOperationResult.Unauthorized ignored ->
                    ResponseEntity.status(HttpStatus.FORBIDDEN).build();
            case MemoryOperationResult.PolicyDenied ignored ->
                    ResponseEntity.status(HttpStatus.FORBIDDEN).build();
            case MemoryOperationResult.InvalidInput ignored ->
                    ResponseEntity.badRequest().build();
            default -> ResponseEntity.badRequest().build();
        };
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
        if (body.expectedVersion() == null) {
            return ResponseEntity.badRequest().build();
        }
        if (body.operationToken() == null || body.operationToken().isBlank()) {
            return ResponseEntity.badRequest().build();
        }
        MemoryOperationResult result = memoryService.updateFactV2(
                claims.tenantId(), claims.subject(),
                factId, body.content(), body.category(),
                body.expectedVersion(), ActorType.USER,
                body.operationToken());
        return switch (result) {
            case MemoryOperationResult.Corrected c ->
                    ResponseEntity.ok(MemoryFactResponse.from(c.updated()));
            case MemoryOperationResult.Stored s ->
                    ResponseEntity.ok(MemoryFactResponse.from(s.fact()));
            case MemoryOperationResult.VersionConflict vc ->
                    ResponseEntity.status(HttpStatus.CONFLICT).build();
            case MemoryOperationResult.NotFound ignored ->
                    ResponseEntity.notFound().build();
            case MemoryOperationResult.PolicyDenied ignored ->
                    ResponseEntity.status(HttpStatus.FORBIDDEN).build();
            case MemoryOperationResult.InvalidInput ignored ->
                    ResponseEntity.badRequest().build();
            default -> ResponseEntity.notFound().build();
        };
    }

    @DeleteMapping("/facts/{factId}")
    public ResponseEntity<Void> forgetFact(
            @PathVariable String factId,
            @RequestParam Long expectedVersion,
            @RequestParam String operationToken,
            HttpServletRequest request) {
        TokenClaims claims = requireClaims(request);
        if (claims == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        MemoryOperationResult result = memoryService.forgetByIdV2(
                claims.tenantId(), claims.subject(), factId,
                expectedVersion, ActorType.USER, operationToken);
        return switch (result) {
            case MemoryOperationResult.Forgotten ignored ->
                    ResponseEntity.noContent().build();
            case MemoryOperationResult.VersionConflict ignored ->
                    ResponseEntity.status(HttpStatus.CONFLICT).build();
            case MemoryOperationResult.NotFound ignored ->
                    ResponseEntity.notFound().build();
            case MemoryOperationResult.PolicyDenied ignored ->
                    ResponseEntity.status(HttpStatus.FORBIDDEN).build();
            default -> ResponseEntity.notFound().build();
        };
    }

    @PatchMapping("/facts/{factId}/scope")
    public ResponseEntity<MemoryFactResponse> changeScope(
            @PathVariable String factId,
            @Valid @RequestBody ChangeScopeRequest body,
            HttpServletRequest request) {
        TokenClaims claims = requireClaims(request);
        if (claims == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        if (body.operationToken() == null || body.operationToken().isBlank()) {
            return ResponseEntity.badRequest().build();
        }
        MemoryOperationResult result = memoryService.changeScopeV2(
                claims.tenantId(), claims.subject(), factId,
                body.projectId(), body.expectedVersion(),
                body.operationToken());
        return switch (result) {
            case MemoryOperationResult.ScopeChanged s ->
                    ResponseEntity.ok(MemoryFactResponse.from(s.updated()));
            case MemoryOperationResult.VersionConflict vc ->
                    ResponseEntity.status(HttpStatus.CONFLICT).build();
            case MemoryOperationResult.NotFound ignored ->
                    ResponseEntity.notFound().build();
            case MemoryOperationResult.AlreadyForgotten ignored ->
                    ResponseEntity.notFound().build();
            case MemoryOperationResult.PolicyDenied ignored ->
                    ResponseEntity.status(HttpStatus.FORBIDDEN).build();
            case MemoryOperationResult.Unauthorized ignored ->
                    ResponseEntity.status(HttpStatus.FORBIDDEN).build();
            default -> ResponseEntity.badRequest().build();
        };
    }

    @PostMapping("/facts/batch-forget")
    public ResponseEntity<BatchForgetResponse> batchForget(
            @RequestBody @jakarta.validation.constraints.Size(max = 500) List<String> factIds,
            @RequestParam String operationToken,
            HttpServletRequest request) {
        TokenClaims claims = requireClaims(request);
        if (claims == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        MemoryOperationResult result = memoryService.batchForgetV2(
                claims.tenantId(), claims.subject(), factIds, operationToken);
        return switch (result) {
            case MemoryOperationResult.BatchForgetResult r ->
                    ResponseEntity.ok(new BatchForgetResponse(
                            r.forgottenCount(), factIds.size(), r.outcomes()));
            case MemoryOperationResult.PolicyDenied ignored ->
                    ResponseEntity.status(HttpStatus.FORBIDDEN).build();
            default -> ResponseEntity.badRequest().build();
        };
    }

    @DeleteMapping("/facts/by-scope")
    public ResponseEntity<Map<String, Integer>> forgetByScope(
            @RequestParam(required = false) String projectId,
            @RequestParam String operationToken,
            HttpServletRequest request) {
        TokenClaims claims = requireClaims(request);
        if (claims == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        MemoryOperationResult result = memoryService.forgetByScope(
                claims.tenantId(), claims.subject(), projectId, operationToken);
        return switch (result) {
            case MemoryOperationResult.Forgotten f ->
                    ResponseEntity.ok(Map.of("forgotten", f.count()));
            case MemoryOperationResult.PolicyDenied ignored ->
                    ResponseEntity.status(HttpStatus.FORBIDDEN).build();
            case MemoryOperationResult.Unauthorized ignored ->
                    ResponseEntity.status(HttpStatus.FORBIDDEN).build();
            default -> ResponseEntity.badRequest().build();
        };
    }

    @GetMapping("/stats")
    public ResponseEntity<MemoryStatsResponse> getStats(HttpServletRequest request) {
        TokenClaims claims = requireClaims(request);
        if (claims == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        MemoryOperationPolicy.PolicyResult policy =
                operationPolicy.checkListView(claims.tenantId());
        if (!policy.allowed()) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).build();
        }
        MemoryStatsResponse stats = memoryService.getStats(
                claims.tenantId(), claims.subject());
        return ResponseEntity.ok(stats);
    }

    // --- Import / Export ---

    @GetMapping("/export")
    public ResponseEntity<MemoryExportResponse> exportFacts(HttpServletRequest request) {
        TokenClaims claims = requireClaims(request);
        if (claims == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        MemoryOperationPolicy.PolicyResult policy =
                operationPolicy.checkExport(claims.tenantId());
        if (!policy.allowed()) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).build();
        }
        MemoryExportResponse export = memoryService.exportFacts(
                claims.tenantId(), claims.subject());
        return ResponseEntity.ok(export);
    }

    @PostMapping("/import/preview")
    public ResponseEntity<ImportPreviewResponse> previewImport(
            @RequestBody MemoryImportRequest body,
            HttpServletRequest request) {
        TokenClaims claims = requireClaims(request);
        if (claims == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        MemoryOperationPolicy.PolicyResult policy =
                operationPolicy.checkImport(claims.tenantId());
        if (!policy.allowed()) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).build();
        }
        ImportPreviewResponse preview = memoryService.previewImport(
                claims.tenantId(), claims.subject(), body);
        return ResponseEntity.ok(preview);
    }

    @PostMapping("/import/confirm")
    public ResponseEntity<MemoryImportResponse> confirmImport(
            @Valid @RequestBody ImportConfirmRequest body,
            HttpServletRequest request) {
        TokenClaims claims = requireClaims(request);
        if (claims == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        MemoryOperationResult result = memoryService.confirmImport(
                claims.tenantId(), claims.subject(),
                body.previewToken(), body.allowResurrection(),
                body.operationToken());
        return switch (result) {
            case MemoryOperationResult.ImportResult ir ->
                    ResponseEntity.ok(ir.summary());
            case MemoryOperationResult.ExpiredIdentity ignored ->
                    ResponseEntity.status(HttpStatus.GONE).build();
            case MemoryOperationResult.PolicyDenied ignored ->
                    ResponseEntity.status(HttpStatus.FORBIDDEN).build();
            default -> ResponseEntity.badRequest().build();
        };
    }

    @Deprecated
    @PostMapping("/import")
    public ResponseEntity<Void> importFacts(
            @RequestBody MemoryImportRequest body,
            HttpServletRequest request) {
        return ResponseEntity.status(HttpStatus.GONE).build();
    }

    @GetMapping("/corrections")
    public ResponseEntity<Page<FactCorrectionResponse>> listCorrections(
            Pageable pageable,
            HttpServletRequest request) {
        TokenClaims claims = requireClaims(request);
        if (claims == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        MemoryOperationPolicy.PolicyResult policy =
                operationPolicy.checkListView(claims.tenantId());
        if (!policy.allowed()) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).build();
        }
        Page<FactCorrectionResponse> page = memoryService
                .listCorrections(claims.tenantId(), claims.subject(), pageable)
                .map(FactCorrectionResponse::from);
        return ResponseEntity.ok(page);
    }

    @GetMapping("/facts/{factId}/corrections")
    public ResponseEntity<List<FactCorrectionResponse>> listCorrectionsForFact(
            @PathVariable String factId,
            HttpServletRequest request) {
        TokenClaims claims = requireClaims(request);
        if (claims == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        MemoryOperationPolicy.PolicyResult policy =
                operationPolicy.checkListView(claims.tenantId());
        if (!policy.allowed()) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).build();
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
}
