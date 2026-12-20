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
package ai.evacortex.nyravio.artifact;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ai.evacortex.nyravio.chat.ThreadService;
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
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

@ExtendWith(MockitoExtension.class)
class ArtifactControllerTest {

    private static final String TENANT = "tenant-1";
    private static final String USER_ID = "user-1";
    private static final String THREAD_ID = "thread-1";
    private static final String ARTIFACT_ID = "art-abc";

    @Mock private ArtifactService artifactService;
    @Mock private ThreadService threadService;
    @Mock private HttpServletRequest httpRequest;

    private ArtifactController controller;
    private TokenClaims claims;

    @BeforeEach
    void setUp() {
        controller = new ArtifactController(artifactService, threadService);
        claims = new TokenClaims(USER_ID, TENANT, Role.USER, TokenType.ACCESS, "jti-1",
                Instant.now().plusSeconds(3600));
    }

    // ---- listArtifacts ----

    @Test
    void listArtifactsReturnsOk() {
        when(httpRequest.getAttribute("tokenClaims")).thenReturn(claims);
        Artifact a = makeArtifact(1);
        when(artifactService.listByThread(THREAD_ID, TENANT)).thenReturn(List.of(a));

        ResponseEntity<List<ArtifactSummaryResponse>> response =
                controller.listArtifacts(THREAD_ID, httpRequest);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).hasSize(1);
        assertThat(response.getBody().get(0).artifactId()).isEqualTo(ARTIFACT_ID);
    }

    @Test
    void listArtifactsReturns401WhenNoClaims() {
        when(httpRequest.getAttribute("tokenClaims")).thenReturn(null);

        ResponseEntity<List<ArtifactSummaryResponse>> response =
                controller.listArtifacts(THREAD_ID, httpRequest);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
    }

    // ---- getArtifact ----

    @Test
    void getArtifactReturnsLatestVersion() {
        when(httpRequest.getAttribute("tokenClaims")).thenReturn(claims);
        Artifact a = makeArtifact(3);
        a.setContent("version 3 content");
        when(artifactService.getLatestArtifact(ARTIFACT_ID, TENANT)).thenReturn(a);

        ResponseEntity<ArtifactResponse> response =
                controller.getArtifact(ARTIFACT_ID, httpRequest);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().version()).isEqualTo(3);
        assertThat(response.getBody().content()).isEqualTo("version 3 content");
    }

    @Test
    void getArtifactReturns404WhenNotFound() {
        when(httpRequest.getAttribute("tokenClaims")).thenReturn(claims);
        when(artifactService.getLatestArtifact(ARTIFACT_ID, TENANT)).thenReturn(null);

        ResponseEntity<ArtifactResponse> response =
                controller.getArtifact(ARTIFACT_ID, httpRequest);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
    }

    @Test
    void getArtifactReturns401WhenNoClaims() {
        when(httpRequest.getAttribute("tokenClaims")).thenReturn(null);

        ResponseEntity<ArtifactResponse> response =
                controller.getArtifact(ARTIFACT_ID, httpRequest);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
    }

    // ---- listVersions ----

    @Test
    void listVersionsReturnsAllVersionsDescending() {
        when(httpRequest.getAttribute("tokenClaims")).thenReturn(claims);
        Artifact v3 = makeArtifact(3);
        Artifact v2 = makeArtifact(2);
        Artifact v1 = makeArtifact(1);
        when(artifactService.getLatestArtifact(ARTIFACT_ID, TENANT)).thenReturn(v3);
        when(artifactService.listVersions(ARTIFACT_ID, TENANT)).thenReturn(List.of(v3, v2, v1));

        ResponseEntity<List<ArtifactVersionSummary>> response =
                controller.listVersions(ARTIFACT_ID, httpRequest);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).hasSize(3);
        assertThat(response.getBody().get(0).version()).isEqualTo(3);
        assertThat(response.getBody().get(1).version()).isEqualTo(2);
        assertThat(response.getBody().get(2).version()).isEqualTo(1);
    }

    @Test
    void listVersionsReturns404WhenArtifactNotFound() {
        when(httpRequest.getAttribute("tokenClaims")).thenReturn(claims);
        when(artifactService.getLatestArtifact(ARTIFACT_ID, TENANT)).thenReturn(null);

        ResponseEntity<List<ArtifactVersionSummary>> response =
                controller.listVersions(ARTIFACT_ID, httpRequest);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
    }

    @Test
    void listVersionsReturns401WhenNoClaims() {
        when(httpRequest.getAttribute("tokenClaims")).thenReturn(null);

        ResponseEntity<List<ArtifactVersionSummary>> response =
                controller.listVersions(ARTIFACT_ID, httpRequest);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
    }

    @Test
    void listVersionsVerifiesThreadOwnership() {
        when(httpRequest.getAttribute("tokenClaims")).thenReturn(claims);
        Artifact latest = makeArtifact(1);
        when(artifactService.getLatestArtifact(ARTIFACT_ID, TENANT)).thenReturn(latest);
        when(artifactService.listVersions(ARTIFACT_ID, TENANT)).thenReturn(List.of(latest));

        controller.listVersions(ARTIFACT_ID, httpRequest);

        verify(threadService).getThread(THREAD_ID, TENANT, USER_ID);
    }

    // ---- getArtifactVersion ----

    @Test
    void getArtifactVersionReturnsSpecificVersion() {
        when(httpRequest.getAttribute("tokenClaims")).thenReturn(claims);
        Artifact v2 = makeArtifact(2);
        v2.setContent("version 2 content");
        when(artifactService.getArtifactVersion(ARTIFACT_ID, TENANT, 2)).thenReturn(v2);

        ResponseEntity<ArtifactResponse> response =
                controller.getArtifactVersion(ARTIFACT_ID, 2, httpRequest);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().version()).isEqualTo(2);
        assertThat(response.getBody().content()).isEqualTo("version 2 content");
    }

    @Test
    void getArtifactVersionReturns404WhenVersionNotFound() {
        when(httpRequest.getAttribute("tokenClaims")).thenReturn(claims);
        when(artifactService.getArtifactVersion(ARTIFACT_ID, TENANT, 99)).thenReturn(null);

        ResponseEntity<ArtifactResponse> response =
                controller.getArtifactVersion(ARTIFACT_ID, 99, httpRequest);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
    }

    @Test
    void getArtifactVersionReturns401WhenNoClaims() {
        when(httpRequest.getAttribute("tokenClaims")).thenReturn(null);

        ResponseEntity<ArtifactResponse> response =
                controller.getArtifactVersion(ARTIFACT_ID, 1, httpRequest);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
    }

    @Test
    void getArtifactVersionVerifiesThreadOwnership() {
        when(httpRequest.getAttribute("tokenClaims")).thenReturn(claims);
        Artifact v1 = makeArtifact(1);
        when(artifactService.getArtifactVersion(ARTIFACT_ID, TENANT, 1)).thenReturn(v1);

        controller.getArtifactVersion(ARTIFACT_ID, 1, httpRequest);

        verify(threadService).getThread(THREAD_ID, TENANT, USER_ID);
    }

    @Test
    void getArtifactVersionReturnsBadRequestForZeroVersion() {
        when(httpRequest.getAttribute("tokenClaims")).thenReturn(claims);

        ResponseEntity<ArtifactResponse> response =
                controller.getArtifactVersion(ARTIFACT_ID, 0, httpRequest);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
    }

    @Test
    void getArtifactVersionReturnsBadRequestForNegativeVersion() {
        when(httpRequest.getAttribute("tokenClaims")).thenReturn(claims);

        ResponseEntity<ArtifactResponse> response =
                controller.getArtifactVersion(ARTIFACT_ID, -1, httpRequest);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
    }

    @Test
    void listArtifactsVerifiesThreadOwnership() {
        when(httpRequest.getAttribute("tokenClaims")).thenReturn(claims);
        when(artifactService.listByThread(THREAD_ID, TENANT)).thenReturn(List.of());

        controller.listArtifacts(THREAD_ID, httpRequest);

        verify(threadService).getThread(THREAD_ID, TENANT, USER_ID);
    }

    @Test
    void createsVersionForThreadOwner() {
        when(httpRequest.getAttribute("tokenClaims")).thenReturn(claims);
        Artifact base = makeArtifact(1);
        when(artifactService.getLatestArtifact(ARTIFACT_ID, TENANT)).thenReturn(base);
        when(artifactService.saveEdit(base, USER_ID, "updated")).thenReturn(makeArtifact(2));
        var response = controller.createVersion(ARTIFACT_ID,
                new ArtifactController.VersionRequest("updated", 1), httpRequest);
        verify(threadService).getThread(THREAD_ID, TENANT, USER_ID);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(response.getBody().version()).isEqualTo(2);
    }

    @Test
    void rejectsStaleVersionBeforeSaving() {
        when(httpRequest.getAttribute("tokenClaims")).thenReturn(claims);
        when(artifactService.getLatestArtifact(ARTIFACT_ID, TENANT)).thenReturn(makeArtifact(2));
        var response = controller.createVersion(ARTIFACT_ID,
                new ArtifactController.VersionRequest("updated", 1), httpRequest);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
    }

    // ---- helpers ----

    private Artifact makeArtifact(int version) {
        Artifact a = new Artifact(THREAD_ID, TENANT, ARTIFACT_ID, "code", USER_ID);
        a.setVersion(version);
        a.setTitle("Test Artifact v" + version);
        a.setLanguage("java");
        return a;
    }
}
