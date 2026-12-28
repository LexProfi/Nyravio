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
package ai.evacortex.nyravio.group;

import ai.evacortex.nyravio.identity.TokenClaims;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/groups")
public class GroupController {

    private final GroupService groupService;

    public GroupController(GroupService groupService) {
        this.groupService = groupService;
    }

    @PostMapping
    @PreAuthorize("@perm.has(authentication, 'MANAGE_GROUPS')")
    public ResponseEntity<GroupResponse> create(
            @Valid @RequestBody CreateGroupRequest body,
            HttpServletRequest request) {
        TokenClaims claims = requireClaims(request);
        if (claims == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        Group group = groupService.createGroup(
                claims.tenantId(), body.name(), body.description(), claims.subject());
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(GroupResponse.from(group, 0));
    }

    @GetMapping
    public ResponseEntity<List<GroupResponse>> list(HttpServletRequest request) {
        TokenClaims claims = requireClaims(request);
        if (claims == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        List<GroupResponse> responses = groupService.listGroups(claims.tenantId())
                .stream()
                .map(g -> GroupResponse.from(g, groupService.countMembers(g.getId())))
                .toList();
        return ResponseEntity.ok(responses);
    }

    @GetMapping("/{id}")
    public ResponseEntity<GroupResponse> get(
            @PathVariable String id, HttpServletRequest request) {
        TokenClaims claims = requireClaims(request);
        if (claims == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        Group group = groupService.getGroup(id, claims.tenantId());
        int memberCount = groupService.countMembers(group.getId());
        return ResponseEntity.ok(GroupResponse.from(group, memberCount));
    }

    @PutMapping("/{id}")
    @PreAuthorize("@perm.has(authentication, 'MANAGE_GROUPS')")
    public ResponseEntity<GroupResponse> update(
            @PathVariable String id,
            @Valid @RequestBody UpdateGroupRequest body,
            HttpServletRequest request) {
        TokenClaims claims = requireClaims(request);
        if (claims == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        Group group = groupService.updateGroup(
                id, claims.tenantId(), body.name(), body.description(), claims.subject());
        int memberCount = groupService.countMembers(group.getId());
        return ResponseEntity.ok(GroupResponse.from(group, memberCount));
    }

    @DeleteMapping("/{id}")
    @PreAuthorize("@perm.has(authentication, 'MANAGE_GROUPS')")
    public ResponseEntity<Void> delete(
            @PathVariable String id, HttpServletRequest request) {
        TokenClaims claims = requireClaims(request);
        if (claims == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        groupService.deleteGroup(id, claims.tenantId(), claims.subject());
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/{id}/members")
    @PreAuthorize("@perm.has(authentication, 'MANAGE_GROUPS')")
    public ResponseEntity<GroupMemberResponse> addMember(
            @PathVariable String id,
            @Valid @RequestBody AddMemberRequest body,
            HttpServletRequest request) {
        TokenClaims claims = requireClaims(request);
        if (claims == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        GroupMember member = groupService.addMember(
                id, claims.tenantId(), body.userId(), claims.subject());
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(GroupMemberResponse.from(member));
    }

    @DeleteMapping("/{id}/members/{userId}")
    @PreAuthorize("@perm.has(authentication, 'MANAGE_GROUPS')")
    public ResponseEntity<Void> removeMember(
            @PathVariable String id,
            @PathVariable String userId,
            HttpServletRequest request) {
        TokenClaims claims = requireClaims(request);
        if (claims == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        groupService.removeMember(id, claims.tenantId(), userId, claims.subject());
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/{id}/members")
    public ResponseEntity<List<GroupMemberResponse>> listMembers(
            @PathVariable String id, HttpServletRequest request) {
        TokenClaims claims = requireClaims(request);
        if (claims == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        if (claims.role() == ai.evacortex.nyravio.identity.Role.USER) {
            return ResponseEntity.ok(groupService.listMembers(id, claims.tenantId()).stream()
                    .map(GroupMemberResponse::from).toList());
        }
        List<GroupMemberResponse> responses = groupService
                .directory(id, claims.tenantId());
        return ResponseEntity.ok(responses);
    }

    private TokenClaims requireClaims(HttpServletRequest request) {
        return (TokenClaims) request.getAttribute("tokenClaims");
    }
}
