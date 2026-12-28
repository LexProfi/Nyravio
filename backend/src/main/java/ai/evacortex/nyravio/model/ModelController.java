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
package ai.evacortex.nyravio.model;

import ai.evacortex.nyravio.identity.Role;
import ai.evacortex.nyravio.identity.TokenClaims;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import java.util.List;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/models")
public class ModelController {

    private ModelResponse visible(RegisteredModel model, TokenClaims claims) {
        return ModelResponse.from(model, claims.role() == Role.ADMIN || claims.role() == Role.SYSTEM_ADMIN, capacity);
    }

    private final ModelCapacity capacity;
    private final ModelService modelService;
    private final ModelConnections connections;

    public ModelController(ModelService modelService, ModelConnections connections, ModelCapacity capacity) {
        this.capacity = capacity;
        this.connections = connections;
        this.modelService = modelService;
    }

    @PostMapping
    @PreAuthorize("@perm.has(authentication, 'WRITE_MODELS')")
    public ResponseEntity<ModelResponse> create(
            @Valid @RequestBody CreateModelRequest body,
            HttpServletRequest request) {
        TokenClaims claims = requireClaims(request);
        if (claims == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        RegisteredModel model = modelService.createModel(
                claims.tenantId(), claims.subject(), body);
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(visible(model, claims));
    }

    private static final int DEFAULT_PAGE_SIZE = 50;
    private static final int MAX_PAGE_SIZE = 500;

    @GetMapping
    @PreAuthorize("@perm.has(authentication, 'READ_MODELS')")
    public ResponseEntity<List<ModelResponse>> list(
            @RequestParam(required = false) String after,
            @RequestParam(required = false) Integer size,
            @RequestParam(defaultValue = "false") boolean includeDeleted,
            @RequestParam(defaultValue = "false") boolean excludeUnavailableBindings,
            @RequestParam(defaultValue = "false") boolean requireRoute,
            HttpServletRequest request) {
        TokenClaims claims = requireClaims(request);
        if (claims == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        int pageSize = (size != null)
                ? Math.min(Math.max(1, size), MAX_PAGE_SIZE)
                : MAX_PAGE_SIZE;
        ModelPage page = modelService.listModelsPaginated(
                claims.tenantId(), claims.subject(), claims.role(),
                after, pageSize, includeDeleted);
        // Advance by the authorized page even if every binding on this page is disabled.
        var routes = requireRoute || excludeUnavailableBindings ? connections.availableBindings() : null;
        List<ModelResponse> responses = page.content().stream()
                .filter(model -> !requireRoute || !model.isDeleted())
                .filter(model -> routes == null || (!requireRoute && model.getProviderConnectionId() == null)
                        || routes.test(model.getProviderConnectionId(),
                                model.getBaseModelId() != null ? model.getBaseModelId() : model.getId()))
                .map(model -> visible(model, claims))
                .toList();
        HttpHeaders headers = new HttpHeaders();
        if (requireRoute && responses.isEmpty()) {
            boolean admin = claims.role() == Role.ADMIN || claims.role() == Role.SYSTEM_ADMIN;
            // Only a caller's own visible registrations may affect the member hint.
            String setup = page.content().isEmpty() ? "access" : "unroutable";
            if (admin) {
                if (!routes.configured()) setup = "connect";
                else if (!routes.enabled()) setup = "disabled";
                else if (page.content().isEmpty()) setup = "register";
            }
            headers.set("X-Model-Setup", setup);
        }
        headers.set("X-Has-More", String.valueOf(page.hasMore()));
        if (page.nextCursor() != null) {
            headers.set("X-Next-Cursor", page.nextCursor());
        }
        return ResponseEntity.ok().headers(headers).body(responses);
    }

    @GetMapping("/{id}")
    @PreAuthorize("@perm.has(authentication, 'READ_MODELS')")
    public ResponseEntity<ModelResponse> get(
            @PathVariable String id, HttpServletRequest request) {
        TokenClaims claims = requireClaims(request);
        if (claims == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        RegisteredModel model = modelService.getModel(
                id, claims.tenantId(), claims.subject(), claims.role());
        return ResponseEntity.ok(visible(model, claims));
    }

    @PatchMapping("/{id}")
    @PreAuthorize("@perm.has(authentication, 'WRITE_MODELS')")
    public ResponseEntity<ModelResponse> update(
            @PathVariable String id,
            @Valid @RequestBody UpdateModelRequest body,
            HttpServletRequest request) {
        TokenClaims claims = requireClaims(request);
        if (claims == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        RegisteredModel model = modelService.updateModel(
                id, claims.tenantId(), claims.subject(), claims.role(), body);
        return ResponseEntity.ok(visible(model, claims));
    }

    @PostMapping("/{id}/delete")
    @PreAuthorize("@perm.has(authentication, 'WRITE_MODELS')")
    public ResponseEntity<Void> softDelete(
            @PathVariable String id, HttpServletRequest request) {
        TokenClaims claims = requireClaims(request);
        if (claims == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        modelService.softDeleteModel(id, claims.tenantId(), claims.subject(), claims.role());
        return ResponseEntity.noContent().build();
    }

    public record Reassignment(@jakarta.validation.constraints.NotBlank String previous,
                               @jakarta.validation.constraints.NotNull @jakarta.validation.constraints.PositiveOrZero Integer target) {}

    @PostMapping("/{id}/connection")
    @PreAuthorize("hasAnyRole('ADMIN','SYSTEM_ADMIN') and @perm.has(authentication, 'WRITE_MODELS')")
    public ResponseEntity<ModelResponse> reassign(@PathVariable String id, @Valid @RequestBody Reassignment body,
                                                   HttpServletRequest request) {
        TokenClaims claims = requireClaims(request);
        if (claims == null) return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        return ResponseEntity.ok(visible(modelService.reassign(claims.tenantId(), claims.subject(), id,
                body.previous(), body.target()), claims));
    }

    @PostMapping("/{id}/restore")
    @PreAuthorize("@perm.has(authentication, 'WRITE_MODELS')")
    public ResponseEntity<ModelResponse> restore(
            @PathVariable String id, HttpServletRequest request) {
        TokenClaims claims = requireClaims(request);
        if (claims == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        RegisteredModel model = modelService.restoreModel(
                id, claims.tenantId(), claims.subject(), claims.role());
        return ResponseEntity.ok(visible(model, claims));
    }

    @PostMapping("/{id}/default")
    @PreAuthorize("hasAnyRole('ADMIN','SYSTEM_ADMIN') and @perm.has(authentication, 'WRITE_MODELS')")
    public ResponseEntity<ModelResponse> setDefault(
            @PathVariable String id, HttpServletRequest request) {
        TokenClaims claims = requireClaims(request);
        if (claims == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        RegisteredModel model = modelService.setDefaultModel(
                id, claims.tenantId(), claims.subject(), claims.role());
        return ResponseEntity.ok(visible(model, claims));
    }

    private TokenClaims requireClaims(HttpServletRequest request) {
        return (TokenClaims) request.getAttribute("tokenClaims");
    }
}
