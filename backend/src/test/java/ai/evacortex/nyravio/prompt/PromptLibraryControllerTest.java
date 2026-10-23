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
package ai.evacortex.nyravio.prompt;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ai.evacortex.nyravio.identity.Role;
import ai.evacortex.nyravio.identity.TokenClaims;
import ai.evacortex.nyravio.identity.TokenType;
import jakarta.servlet.http.HttpServletRequest;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

@ExtendWith(MockitoExtension.class)
class PromptLibraryControllerTest {

    private static final String TENANT = "tenant-1";
    private static final String USER_ID = "user-1";
    private static final String PROMPT_ID = "prompt-abc";

    @Mock private PromptLibraryService service;
    @Mock private HttpServletRequest httpRequest;

    private PromptLibraryController controller;
    private TokenClaims claims;

    @BeforeEach
    void setUp() {
        controller = new PromptLibraryController(service);
        claims = new TokenClaims(USER_ID, TENANT, Role.USER, TokenType.ACCESS, "jti-1",
                Instant.now().plusSeconds(3600));
    }

    @Test
    void listPromptsReturnsPage() {
        when(httpRequest.getAttribute("tokenClaims")).thenReturn(claims);
        PromptTemplate template = makeTemplate();
        Page<PromptTemplate> page = new PageImpl<>(List.of(template));
        when(service.listAccessiblePrompts(eq(TENANT), eq(USER_ID), isNull(), isNull(), any(Pageable.class)))
                .thenReturn(page);
        when(service.parseVariables(any())).thenReturn(List.of());

        ResponseEntity<Page<PromptResponse>> response =
                controller.listPrompts(null, null, PageRequest.of(0, 20), httpRequest);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().getTotalElements()).isEqualTo(1);
    }

    @Test
    void listPromptsReturns401WhenNoClaims() {
        when(httpRequest.getAttribute("tokenClaims")).thenReturn(null);

        ResponseEntity<Page<PromptResponse>> response =
                controller.listPrompts(null, null, PageRequest.of(0, 20), httpRequest);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(response.getBody()).isNull();
    }

    @Test
    void getPromptReturnsResponse() {
        when(httpRequest.getAttribute("tokenClaims")).thenReturn(claims);
        PromptTemplate template = makeTemplate();
        when(service.getPrompt(TENANT, USER_ID, PROMPT_ID)).thenReturn(template);
        when(service.parseVariables(any())).thenReturn(List.of());

        ResponseEntity<PromptResponse> response =
                controller.getPrompt(PROMPT_ID, httpRequest);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().title()).isEqualTo("Test Prompt");
    }

    @Test
    void getPromptReturns404WhenNotFound() {
        when(httpRequest.getAttribute("tokenClaims")).thenReturn(claims);
        when(service.getPrompt(TENANT, USER_ID, PROMPT_ID)).thenReturn(null);

        ResponseEntity<PromptResponse> response =
                controller.getPrompt(PROMPT_ID, httpRequest);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(response.getBody()).isNull();
    }

    @Test
    void createPromptReturns201() {
        when(httpRequest.getAttribute("tokenClaims")).thenReturn(claims);
        CreatePromptRequest body = new CreatePromptRequest(
                "New Prompt", "Description", "System text", null,
                "coding", "PRIVATE", null, null);
        PromptTemplate created = makeTemplate();
        when(service.createPrompt(TENANT, USER_ID, body)).thenReturn(created);
        when(service.parseVariables(any())).thenReturn(List.of());

        ResponseEntity<PromptResponse> response =
                controller.createPrompt(body, httpRequest);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(response.getBody()).isNotNull();
    }

    @Test
    void updatePromptReturnsUpdated() {
        when(httpRequest.getAttribute("tokenClaims")).thenReturn(claims);
        UpdatePromptRequest body = new UpdatePromptRequest(
                "Updated Title", "Updated desc", "Updated system", null,
                "writing", "PRIVATE", null, null);
        PromptTemplate updated = makeTemplate();
        updated.setTitle("Updated Title");
        when(service.updatePrompt(TENANT, USER_ID, PROMPT_ID, body)).thenReturn(updated);
        when(service.parseVariables(any())).thenReturn(List.of());

        ResponseEntity<PromptResponse> response =
                controller.updatePrompt(PROMPT_ID, body, httpRequest);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().title()).isEqualTo("Updated Title");
    }

    @Test
    void updatePromptReturns404WhenNotFound() {
        when(httpRequest.getAttribute("tokenClaims")).thenReturn(claims);
        UpdatePromptRequest body = new UpdatePromptRequest(
                "Title", null, "System", null, null, "PRIVATE", null, null);
        when(service.updatePrompt(TENANT, USER_ID, PROMPT_ID, body)).thenReturn(null);

        ResponseEntity<PromptResponse> response =
                controller.updatePrompt(PROMPT_ID, body, httpRequest);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(response.getBody()).isNull();
    }

    @Test
    void deletePromptReturns204() {
        when(httpRequest.getAttribute("tokenClaims")).thenReturn(claims);
        when(service.deletePrompt(TENANT, USER_ID, PROMPT_ID)).thenReturn(true);

        ResponseEntity<Void> response = controller.deletePrompt(PROMPT_ID, httpRequest);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);
        verify(service).deletePrompt(TENANT, USER_ID, PROMPT_ID);
    }

    @Test
    void deletePromptReturns404WhenNotFound() {
        when(httpRequest.getAttribute("tokenClaims")).thenReturn(claims);
        when(service.deletePrompt(TENANT, USER_ID, PROMPT_ID)).thenReturn(false);

        ResponseEntity<Void> response = controller.deletePrompt(PROMPT_ID, httpRequest);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
    }

    @Test
    void duplicatePromptReturns201() {
        when(httpRequest.getAttribute("tokenClaims")).thenReturn(claims);
        PromptTemplate copy = makeTemplate();
        when(service.duplicatePrompt(TENANT, USER_ID, PROMPT_ID)).thenReturn(copy);
        when(service.parseVariables(any())).thenReturn(List.of());

        ResponseEntity<PromptResponse> response =
                controller.duplicatePrompt(PROMPT_ID, httpRequest);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(response.getBody()).isNotNull();
    }

    @Test
    void listCategoriesReturnsList() {
        when(httpRequest.getAttribute("tokenClaims")).thenReturn(claims);
        when(service.listCategories(TENANT, USER_ID))
                .thenReturn(List.of("coding", "writing", "analysis"));

        ResponseEntity<List<String>> response = controller.listCategories(httpRequest);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).containsExactly("coding", "writing", "analysis");
    }

    @Test
    void listFeaturedReturnsList() {
        when(httpRequest.getAttribute("tokenClaims")).thenReturn(claims);
        PromptTemplate featured = makeTemplate();
        featured.setFeatured(true);
        featured.setFeaturedPosition(0);
        when(service.listFeatured(TENANT)).thenReturn(List.of(featured));
        when(service.parseVariables(any())).thenReturn(List.of());

        ResponseEntity<List<PromptResponse>> response =
                controller.listFeatured(httpRequest);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).hasSize(1);
        assertThat(response.getBody().get(0).featured()).isTrue();
    }

    private PromptTemplate makeTemplate() {
        return new PromptTemplate(
                TENANT, USER_ID, "Test Prompt",
                "System component", "User component",
                "coding", PromptVisibility.PRIVATE, null);
    }
}
