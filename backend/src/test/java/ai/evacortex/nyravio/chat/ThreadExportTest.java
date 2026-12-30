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
package ai.evacortex.nyravio.chat;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ai.evacortex.nyravio.identity.TokenClaims;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.mock.web.MockHttpServletRequest;

class ThreadExportTest {
    @ParameterizedTest
    @CsvSource({"Aurora · План и резерв,Aurora.md", "Бюджет 🌍,conversation.md", "Plan   2026,Plan_2026.md"})
    void boundsFilenameAfterFilteringTheTitle(String title, String filename) {
        var threads = mock(ThreadService.class);
        var export = mock(ConversationExportService.class);
        var controller = new ThreadController(threads, null, export);
        var thread = new ChatThread("tenant", "owner", title, null, null, null);
        var claims = mock(TokenClaims.class);
        when(claims.tenantId()).thenReturn("tenant");
        when(claims.subject()).thenReturn("owner");
        when(threads.getThread("thread", "tenant", "owner")).thenReturn(thread);
        when(export.exportAsMarkdown(thread)).thenReturn("Фрагмент");
        var request = new MockHttpServletRequest();
        request.setAttribute("tokenClaims", claims);
        var response = controller.export("thread", "markdown", request);
        assertThat(response.getHeaders().getContentDisposition().getFilename()).isEqualTo(filename);
        assertThat(response.getBody()).isEqualTo("Фрагмент".getBytes(java.nio.charset.StandardCharsets.UTF_8));
    }
}
