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
package ai.evacortex.nyravio.folder;

import ai.evacortex.nyravio.identity.TokenClaims;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/folders")
public class FolderController {

    private final FolderService folderService;

    public FolderController(FolderService folderService) {
        this.folderService = folderService;
    }

    @PostMapping
    public ResponseEntity<FolderResponse> create(
            @Valid @RequestBody CreateFolderRequest body,
            HttpServletRequest request) {
        TokenClaims claims = requireClaims(request);
        if (claims == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        Folder folder = folderService.createFolder(
                claims.tenantId(), claims.subject(),
                body.name(), body.parentFolderId(), body.position());
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(FolderResponse.from(folder));
    }

    @GetMapping
    public ResponseEntity<List<FolderResponse>> list(HttpServletRequest request) {
        TokenClaims claims = requireClaims(request);
        if (claims == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        List<Folder> folders = folderService.listFolders(
                claims.tenantId(), claims.subject());
        List<FolderResponse> response = folders.stream()
                .map(FolderResponse::from).toList();
        return ResponseEntity.ok(response);
    }

    @GetMapping("/{id}")
    public ResponseEntity<FolderResponse> get(
            @PathVariable String id, HttpServletRequest request) {
        TokenClaims claims = requireClaims(request);
        if (claims == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        Folder folder = folderService.getFolder(
                id, claims.tenantId(), claims.subject());
        return ResponseEntity.ok(FolderResponse.from(folder));
    }

    @PatchMapping("/{id}")
    public ResponseEntity<FolderResponse> update(
            @PathVariable String id,
            @Valid @RequestBody UpdateFolderRequest body,
            HttpServletRequest request) {
        TokenClaims claims = requireClaims(request);
        if (claims == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        boolean moveToRoot = Boolean.TRUE.equals(body.moveToRoot());
        Folder folder = folderService.updateFolder(
                id, claims.tenantId(), claims.subject(),
                body.name(), body.parentFolderId(), moveToRoot,
                body.position(), body.expanded(),
                body.items(), body.data(), body.meta());
        return ResponseEntity.ok(FolderResponse.from(folder));
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Void> delete(
            @PathVariable String id, HttpServletRequest request) {
        TokenClaims claims = requireClaims(request);
        if (claims == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        folderService.deleteFolder(id, claims.tenantId(), claims.subject());
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/{id}/items")
    public ResponseEntity<FolderResponse> addItem(
            @PathVariable String id,
            @Valid @RequestBody FolderItemRequest body,
            HttpServletRequest request) {
        TokenClaims claims = requireClaims(request);
        if (claims == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        Folder folder = folderService.addItem(
                id, claims.tenantId(), claims.subject(),
                body.type(), body.id());
        return ResponseEntity.ok(FolderResponse.from(folder));
    }

    @DeleteMapping("/{id}/items/{itemType}/{itemId}")
    public ResponseEntity<Void> removeItem(
            @PathVariable String id,
            @PathVariable String itemType,
            @PathVariable String itemId,
            HttpServletRequest request) {
        TokenClaims claims = requireClaims(request);
        if (claims == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        folderService.removeItem(
                id, claims.tenantId(), claims.subject(), itemType, itemId);
        return ResponseEntity.noContent().build();
    }

    private TokenClaims requireClaims(HttpServletRequest request) {
        return (TokenClaims) request.getAttribute("tokenClaims");
    }
}
