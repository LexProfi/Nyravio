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
package ai.evacortex.nyravio.agent;

import ai.evacortex.nyravio.identity.TokenClaims;
import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import java.util.Map;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/agent-tasks")
public class AgentTaskController {

    private final AgentTaskService taskService;

    public AgentTaskController(AgentTaskService taskService) {
        this.taskService = taskService;
    }

    @GetMapping
    public ResponseEntity<Page<AgentTaskResponse>> listTasks(
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size,
            @RequestParam(required = false) String state,
            HttpServletRequest request) {
        TokenClaims claims = requireClaims(request);
        if (claims == null) return ResponseEntity.status(401).build();

        int clampedPage = Math.max(page, 0);
        int clampedSize = Math.min(Math.max(size, 1), 100);
        PageRequest pageable = PageRequest.of(clampedPage, clampedSize);

        Page<AgentTask> tasks;
        if (state != null && !state.isBlank()) {
            TaskState taskState;
            try {
                taskState = TaskState.valueOf(state.toUpperCase());
            } catch (IllegalArgumentException e) {
                return ResponseEntity.badRequest().build();
            }
            tasks = taskService.listTasks(
                    claims.tenantId(), claims.subject(), taskState, pageable);
        } else {
            tasks = taskService.listTasks(
                    claims.tenantId(), claims.subject(), pageable);
        }

        return ResponseEntity.ok(tasks.map(AgentTaskResponse::from));
    }

    @GetMapping("/{taskId}")
    public ResponseEntity<AgentTaskResponse> getTask(
            @PathVariable String taskId, HttpServletRequest request) {
        TokenClaims claims = requireClaims(request);
        if (claims == null) return ResponseEntity.status(401).build();

        AgentTask task = taskService.getTaskForOwner(
                taskId, claims.tenantId(), claims.subject());
        return ResponseEntity.ok(AgentTaskResponse.from(task));
    }

    @GetMapping("/{taskId}/steps")
    public ResponseEntity<List<AgentTaskStepResponse>> getSteps(
            @PathVariable String taskId, HttpServletRequest request) {
        TokenClaims claims = requireClaims(request);
        if (claims == null) return ResponseEntity.status(401).build();

        taskService.getTaskForOwner(taskId, claims.tenantId(), claims.subject());
        List<AgentTaskStep> steps = taskService.getSteps(taskId, claims.tenantId());
        return ResponseEntity.ok(steps.stream()
                .map(AgentTaskStepResponse::from).toList());
    }

    @PostMapping("/{taskId}/cancel")
    public ResponseEntity<Map<String, Object>> cancelTask(
            @PathVariable String taskId,
            @RequestBody(required = false) CancelRequest body,
            HttpServletRequest request) {
        TokenClaims claims = requireClaims(request);
        if (claims == null) return ResponseEntity.status(401).build();

        String reason = body != null && body.reason() != null
                ? body.reason() : "User cancelled";
        boolean cancelled = taskService.tryCancelTask(
                taskId, claims.tenantId(), claims.subject(), reason);

        return ResponseEntity.ok(Map.of("cancelled", cancelled));
    }

    @GetMapping("/active")
    public ResponseEntity<Page<AgentTaskResponse>> getActiveTasks(
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "50") int size,
            HttpServletRequest request) {
        TokenClaims claims = requireClaims(request);
        if (claims == null) return ResponseEntity.status(401).build();

        int clampedPage = Math.max(page, 0);
        int clampedSize = Math.min(Math.max(size, 1), 100);
        Page<AgentTask> tasks = taskService.getActiveTasks(
                claims.tenantId(), claims.subject(),
                PageRequest.of(clampedPage, clampedSize));
        return ResponseEntity.ok(tasks.map(AgentTaskResponse::from));
    }

    private TokenClaims requireClaims(HttpServletRequest request) {
        return (TokenClaims) request.getAttribute("tokenClaims");
    }

    record CancelRequest(String reason) {}
}
