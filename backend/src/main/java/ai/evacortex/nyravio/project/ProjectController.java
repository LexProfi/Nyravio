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
package ai.evacortex.nyravio.project;

import ai.evacortex.nyravio.identity.TokenClaims;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import java.util.List;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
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
@RequestMapping("/api/projects")
public class ProjectController {

    private final ProjectService projectService;

    public ProjectController(ProjectService projectService) {
        this.projectService = projectService;
    }

    @PostMapping
    public ResponseEntity<ProjectResponse> create(
            @Valid @RequestBody CreateProjectRequest body,
            HttpServletRequest request) {
        TokenClaims claims = requireClaims(request);
        if (claims == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        Project project = projectService.createProject(
                claims.tenantId(), claims.subject(), body.name(), body.description(),
                body.systemPrompt());
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(ProjectResponse.from(project, 0));
    }

    @GetMapping
    public ResponseEntity<Page<ProjectResponse>> list(Pageable pageable, HttpServletRequest request) {
        TokenClaims claims = requireClaims(request);
        if (claims == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        Page<Project> page = projectService.listProjects(claims.tenantId(), claims.subject(), pageable);
        var counts = projectService.memberCounts(claims.tenantId(), page);
        Page<ProjectResponse> response = page.map(
                p -> ProjectResponse.from(p, counts.getOrDefault(p.getId(), 0L)));
        return ResponseEntity.ok(response);
    }

    @GetMapping("/{id}")
    public ResponseEntity<ProjectResponse> get(@PathVariable String id, HttpServletRequest request) {
        TokenClaims claims = requireClaims(request);
        if (claims == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        Project project = projectService.getProject(id, claims.tenantId(), claims.subject(), claims.role());
        long memberCount = projectService.countMembers(id);
        return ResponseEntity.ok(ProjectResponse.from(project, memberCount,
                !projectService.hasAccess(project, claims.subject())));
    }

    @PatchMapping("/{id}")
    public ResponseEntity<ProjectResponse> update(
            @PathVariable String id,
            @Valid @RequestBody UpdateProjectRequest body,
            HttpServletRequest request) {
        TokenClaims claims = requireClaims(request);
        if (claims == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        Project project = projectService.updateProject(
                id, claims.tenantId(), claims.subject(),
                body.name(), body.description(), body.settings(),
                body.systemPrompt());
        long memberCount = projectService.countMembers(id);
        return ResponseEntity.ok(ProjectResponse.from(project, memberCount));
    }

    @PostMapping("/{id}/archive")
    public ResponseEntity<ProjectResponse> archive(@PathVariable String id, HttpServletRequest request) {
        TokenClaims claims = requireClaims(request);
        if (claims == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        Project project = projectService.archiveProject(id, claims.tenantId(), claims.subject());
        long memberCount = projectService.countMembers(id);
        return ResponseEntity.ok(ProjectResponse.from(project, memberCount));
    }

    @PostMapping("/{id}/deletion-request")
    public ResponseEntity<ProjectResponse> requestDeletion(@PathVariable String id, HttpServletRequest request) {
        TokenClaims claims = requireClaims(request);
        if (claims == null) return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        Project project = projectService.requestDeletion(id, claims.tenantId(), claims.subject());
        return ResponseEntity.ok(ProjectResponse.from(project, projectService.countMembers(id)));
    }

    @PostMapping("/{id}/restore")
    public ResponseEntity<ProjectResponse> restore(@PathVariable String id, HttpServletRequest request) {
        TokenClaims claims = requireClaims(request);
        if (claims == null) return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        Project project = projectService.restoreProject(id, claims.tenantId(), claims.subject());
        return ResponseEntity.ok(ProjectResponse.from(project, projectService.countMembers(id)));
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Void> delete(@PathVariable String id, HttpServletRequest request) {
        TokenClaims claims = requireClaims(request);
        if (claims == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        projectService.deleteProject(id, claims.tenantId(), claims.subject(), claims.role());
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/{id}/members")
    public ResponseEntity<ProjectMemberResponse> addMember(
            @PathVariable String id,
            @Valid @RequestBody AddProjectMemberRequest body,
            HttpServletRequest request) {
        TokenClaims claims = requireClaims(request);
        if (claims == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        ProjectMember member = projectService.addMember(
                id, claims.tenantId(), claims.subject(), body.userId());
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(ProjectMemberResponse.from(member));
    }

    @DeleteMapping("/{id}/members/{userId}")
    public ResponseEntity<Void> removeMember(
            @PathVariable String id,
            @PathVariable String userId,
            HttpServletRequest request) {
        TokenClaims claims = requireClaims(request);
        if (claims == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        projectService.removeMember(id, claims.tenantId(), claims.subject(), userId);
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/{id}/members")
    public ResponseEntity<List<ProjectMemberResponse>> listMembers(
            @PathVariable String id, HttpServletRequest request) {
        TokenClaims claims = requireClaims(request);
        if (claims == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        var members = projectService.listMembers(id, claims.tenantId(), claims.subject(), claims.role());
        var response = members.stream().map(ProjectMemberResponse::from).toList();
        return ResponseEntity.ok(response);
    }

    private TokenClaims requireClaims(HttpServletRequest request) {
        return (TokenClaims) request.getAttribute("tokenClaims");
    }

    @GetMapping("/archived")
    public ResponseEntity<Page<ProjectService.Listing>> archived(Pageable page, HttpServletRequest request) {
        TokenClaims claims = requireClaims(request);
        if (claims == null) return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        return ResponseEntity.ok(projectService.archived(claims.tenantId(), claims.subject(), page));
    }

    @GetMapping("/deletion-requests")
    public ResponseEntity<Page<ProjectService.Listing>> deletionRequests(Pageable page, HttpServletRequest request) {
        TokenClaims claims = requireClaims(request);
        if (claims == null) return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        return ResponseEntity.ok(projectService.pendingDeletion(claims.tenantId(), claims.subject(), claims.role(), page));
    }
}
