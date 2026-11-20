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

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

import ai.evacortex.nyravio.identity.Role;
import ai.evacortex.nyravio.identity.TokenClaims;
import ai.evacortex.nyravio.identity.TokenType;
import jakarta.servlet.http.HttpServletRequest;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.springframework.data.domain.Pageable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

@ExtendWith(MockitoExtension.class)
class AgentTaskControllerTest {

    private static final String TENANT = "tenant-1";
    private static final String USER = "user-1";
    private static final String THREAD = "thread-1";

    @Mock private AgentTaskService taskService;
    @Mock private HttpServletRequest httpRequest;

    private AgentTaskController controller;
    private TokenClaims claims;

    @BeforeEach
    void setUp() {
        controller = new AgentTaskController(taskService);
        claims = new TokenClaims(USER, TENANT, Role.USER, TokenType.ACCESS, "jti-1",
                Instant.now().plusSeconds(3600));
    }

    // ---- GET (list) ----

    @Test
    void listTasksReturnsPagedResult() {
        when(httpRequest.getAttribute("tokenClaims")).thenReturn(claims);
        AgentTask task = newTask();
        Page<AgentTask> page = new PageImpl<>(List.of(task), PageRequest.of(0, 20), 1);
        when(taskService.listTasks(eq(TENANT), eq(USER), any(PageRequest.class)))
                .thenReturn(page);

        ResponseEntity<Page<AgentTaskResponse>> response =
                controller.listTasks(0, 20, null, httpRequest);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().getTotalElements()).isEqualTo(1);
        assertThat(response.getBody().getContent()).hasSize(1);
        assertThat(response.getBody().getContent().get(0).id()).isEqualTo(task.getId());
    }

    @Test
    void listTasksFiltersByState() {
        when(httpRequest.getAttribute("tokenClaims")).thenReturn(claims);
        AgentTask task = newTask();
        Page<AgentTask> page = new PageImpl<>(List.of(task), PageRequest.of(0, 20), 1);
        when(taskService.listTasks(eq(TENANT), eq(USER), eq(TaskState.QUEUED),
                any(PageRequest.class))).thenReturn(page);

        ResponseEntity<Page<AgentTaskResponse>> response =
                controller.listTasks(0, 20, "QUEUED", httpRequest);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().getContent()).hasSize(1);
    }

    @Test
    void listTasksReturns401WhenNoClaims() {
        when(httpRequest.getAttribute("tokenClaims")).thenReturn(null);

        ResponseEntity<Page<AgentTaskResponse>> response =
                controller.listTasks(0, 20, null, httpRequest);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
    }

    @Test
    void listTasksReturnsBadRequestForInvalidState() {
        when(httpRequest.getAttribute("tokenClaims")).thenReturn(claims);

        ResponseEntity<Page<AgentTaskResponse>> response =
                controller.listTasks(0, 20, "INVALID", httpRequest);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
    }

    @Test
    void listTasksClampsNegativePageToZero() {
        when(httpRequest.getAttribute("tokenClaims")).thenReturn(claims);
        Page<AgentTask> page = new PageImpl<>(List.of(), PageRequest.of(0, 20), 0);
        when(taskService.listTasks(eq(TENANT), eq(USER), eq(PageRequest.of(0, 20))))
                .thenReturn(page);

        ResponseEntity<Page<AgentTaskResponse>> response =
                controller.listTasks(-5, 20, null, httpRequest);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
    }

    @Test
    void listTasksClampsSizeToMax() {
        when(httpRequest.getAttribute("tokenClaims")).thenReturn(claims);
        Page<AgentTask> page = new PageImpl<>(List.of(), PageRequest.of(0, 100), 0);
        when(taskService.listTasks(eq(TENANT), eq(USER), eq(PageRequest.of(0, 100))))
                .thenReturn(page);

        ResponseEntity<Page<AgentTaskResponse>> response =
                controller.listTasks(0, 500, null, httpRequest);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
    }

    // ---- GET /{taskId} ----

    @Test
    void getTaskReturnsOk() {
        when(httpRequest.getAttribute("tokenClaims")).thenReturn(claims);
        AgentTask task = newTask();
        when(taskService.getTaskForOwner(task.getId(), TENANT, USER)).thenReturn(task);

        ResponseEntity<AgentTaskResponse> response =
                controller.getTask(task.getId(), httpRequest);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().id()).isEqualTo(task.getId());
        assertThat(response.getBody().state()).isEqualTo("QUEUED");
        assertThat(response.getBody().executionMode()).isEqualTo("INLINE");
    }

    @Test
    void getTaskReturns401WhenNoClaims() {
        when(httpRequest.getAttribute("tokenClaims")).thenReturn(null);

        ResponseEntity<AgentTaskResponse> response =
                controller.getTask("task-1", httpRequest);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
    }

    @Test
    void getTaskThrows404WhenNotFound() {
        when(httpRequest.getAttribute("tokenClaims")).thenReturn(claims);
        when(taskService.getTaskForOwner("bad-id", TENANT, USER))
                .thenThrow(new AgentTaskNotFoundException("bad-id"));

        assertThatThrownBy(() -> controller.getTask("bad-id", httpRequest))
                .isInstanceOf(AgentTaskNotFoundException.class);
    }

    // ---- GET /{taskId}/steps ----

    @Test
    void getStepsReturnsOk() {
        when(httpRequest.getAttribute("tokenClaims")).thenReturn(claims);
        AgentTask task = newTask();
        when(taskService.getTaskForOwner(task.getId(), TENANT, USER)).thenReturn(task);
        AgentTaskStep step = new AgentTaskStep(
                task.getId(), TENANT, 1, TaskStepType.CONTENT, TaskStepStatus.COMPLETED);
        when(taskService.getSteps(task.getId(), TENANT)).thenReturn(List.of(step));

        ResponseEntity<List<AgentTaskStepResponse>> response =
                controller.getSteps(task.getId(), httpRequest);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).hasSize(1);
        assertThat(response.getBody().get(0).stepNumber()).isEqualTo(1);
        assertThat(response.getBody().get(0).stepType()).isEqualTo("CONTENT");
    }

    @Test
    void getStepsReturns401WhenNoClaims() {
        when(httpRequest.getAttribute("tokenClaims")).thenReturn(null);

        ResponseEntity<List<AgentTaskStepResponse>> response =
                controller.getSteps("task-1", httpRequest);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
    }

    // ---- POST /{taskId}/cancel ----

    @Test
    void cancelTaskReturnsOk() {
        when(httpRequest.getAttribute("tokenClaims")).thenReturn(claims);
        when(taskService.tryCancelTask("task-1", TENANT, USER, "Too slow"))
                .thenReturn(true);

        ResponseEntity<Map<String, Object>> response = controller.cancelTask(
                "task-1",
                new AgentTaskController.CancelRequest("Too slow"),
                httpRequest);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).containsEntry("cancelled", true);
    }

    @Test
    void cancelTaskDefaultsReasonWhenBodyNull() {
        when(httpRequest.getAttribute("tokenClaims")).thenReturn(claims);
        when(taskService.tryCancelTask("task-1", TENANT, USER, "User cancelled"))
                .thenReturn(true);

        ResponseEntity<Map<String, Object>> response =
                controller.cancelTask("task-1", null, httpRequest);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).containsEntry("cancelled", true);
    }

    @Test
    void cancelTaskReturnsFalseForTerminal() {
        when(httpRequest.getAttribute("tokenClaims")).thenReturn(claims);
        when(taskService.tryCancelTask("task-1", TENANT, USER, "User cancelled"))
                .thenReturn(false);

        ResponseEntity<Map<String, Object>> response =
                controller.cancelTask("task-1", null, httpRequest);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).containsEntry("cancelled", false);
    }

    @Test
    void cancelTaskReturns401WhenNoClaims() {
        when(httpRequest.getAttribute("tokenClaims")).thenReturn(null);

        ResponseEntity<Map<String, Object>> response =
                controller.cancelTask("task-1", null, httpRequest);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
    }

    // ---- GET /active ----

    @Test
    void getActiveTasksReturnsOk() {
        when(httpRequest.getAttribute("tokenClaims")).thenReturn(claims);
        AgentTask task = newTask();
        when(taskService.getActiveTasks(eq(TENANT), eq(USER), any(Pageable.class)))
                .thenReturn(new PageImpl<>(new ArrayList<>(List.of(task))));

        ResponseEntity<Page<AgentTaskResponse>> response =
                controller.getActiveTasks(0, 50, httpRequest);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody().getContent()).hasSize(1);
    }

    @Test
    void getActiveTasksReturns401WhenNoClaims() {
        when(httpRequest.getAttribute("tokenClaims")).thenReturn(null);

        ResponseEntity<Page<AgentTaskResponse>> response =
                controller.getActiveTasks(0, 50, httpRequest);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
    }

    @Test
    void getActiveTasksReturnsEmptyPage() {
        when(httpRequest.getAttribute("tokenClaims")).thenReturn(claims);
        when(taskService.getActiveTasks(eq(TENANT), eq(USER), any(Pageable.class)))
                .thenReturn(Page.empty());

        ResponseEntity<Page<AgentTaskResponse>> response =
                controller.getActiveTasks(0, 50, httpRequest);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody().getContent()).isEmpty();
    }

    // ---- helpers ----

    private static AgentTask newTask() {
        return new AgentTask(TENANT, USER, THREAD, null, "gpt-4o",
                TaskExecutionMode.INLINE, 25, 300L, 50);
    }
}
