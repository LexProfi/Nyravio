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
package ai.evacortex.nyravio.corpus;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import ai.evacortex.nyravio.identity.IdentityProperties;
import ai.evacortex.nyravio.identity.Role;
import ai.evacortex.nyravio.identity.TokenClaims;
import ai.evacortex.nyravio.identity.TokenType;
import ai.evacortex.nyravio.secret.SecretResolutionService;
import java.time.Instant;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockHttpServletRequest;
import tools.jackson.databind.ObjectMapper;

class DocumentCitationControllerTest {
    // Fixed output of the original v1 issuer, independent of the current encoder.
    private static final String PATH = "/api/corpora/citations/";
    private static final String TOKEN =
            "eyJ0ZW5hbnQiOiJ0ZW5hbnQiLCJ1c2VyIjoidXNlciIsInByb2plY3QiOiJwcm9qZWN0"
                    + "IiwiY29ycHVzIjoiY29ycHVzIiwiZmlsZSI6ImZpbGUiLCJ2ZXJzaW9uIjoidjEiLCJz"
                    + "dGFydCI6NywiZW5kIjoxMH0.UmrR7jRcRpjIMwQfZ8_RaS0MjIwD5DV1lMWihbJwgs0";
    private static final VectorSearchResult HIT = new VectorSearchResult(
            "chunk", "file", "corpus", 0, "A🌍B", 0.9, "Collection", "note.txt", null, null, "v1", 7);
    private static final DocumentCitationLocator LOCATOR =
            new DocumentCitationLocator("tenant", "user", "project", "corpus", "file", "v1", 7, 10);

    private final VectorSearchService search = mock(VectorSearchService.class);
    private DocumentCitationService citations;
    private DocumentCitationController controller;

    @BeforeEach
    void setUp() {
        var properties = mock(IdentityProperties.class);
        var secrets = mock(SecretResolutionService.class);
        when(properties.signingSecret()).thenReturn("test-ref");
        when(secrets.resolve("test-ref")).thenReturn("citation-compatibility-test-only");
        citations = new DocumentCitationService(new ObjectMapper(), search, properties, secrets);
        controller = new DocumentCitationController(citations);
    }

    @Test
    void issuesAndOpensTheOriginalSignedLinkWithCodePointOffsets() {
        var excerpt = new VectorSearchService.CitationExcerpt("note.txt", "file", "v1", 7, 10, "A🌍B");
        when(search.openCitation(LOCATOR)).thenReturn(Optional.of(excerpt));

        assertThat(citations.link("tenant", "user", "project", HIT)).isEqualTo(PATH + TOKEN);
        var response = controller.open(TOKEN, request("tenant", "user"));
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getHeaders().getCacheControl()).isEqualTo("no-store");
        assertThat(response.getBody()).isEqualTo(excerpt);
    }

    @Test
    void rejectsInvalidTokensAndForeignIdentitiesBeforeLookup() {
        var request = request("tenant", "user");
        assertThat(controller.open(TOKEN, new MockHttpServletRequest()).getStatusCode())
                .isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(controller.open(TOKEN, request("other", "user")).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(controller.open(TOKEN, request("tenant", "other")).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        String oversized = citations.link("tenant", "user", "p".repeat(1600), HIT).substring(PATH.length());
        String altered = TOKEN.substring(0, TOKEN.indexOf('.') + 1) + "A" + TOKEN.substring(TOKEN.indexOf('.') + 2);
        for (String token : new String[]{"missing-separator", "!.!", altered, oversized}) {
            assertThat(controller.open(token, request).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        }
        verifyNoInteractions(search);
    }

    @Test
    void unavailableAndRevokedSourcesReturnTheSameNotFoundResponse() {
        when(search.openCitation(LOCATOR)).thenReturn(Optional.empty()).thenThrow(new IllegalStateException());
        var request = request("tenant", "user");
        assertThat(controller.open(TOKEN, request).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(controller.open(TOKEN, request).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
    }

    private static MockHttpServletRequest request(String tenant, String user) {
        var request = new MockHttpServletRequest();
        request.setAttribute("tokenClaims", new TokenClaims(user, tenant, Role.USER, TokenType.ACCESS,
                "id", Instant.MAX));
        return request;
    }
}
