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
package ai.evacortex.nyravio.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

/**
 * Integration tests for SPA and sandbox security filter chains.
 * Verifies actual HTTP response headers under a live Spring Security context.
 */
@SpringBootTest
@ActiveProfiles("test")
class SpaWebConfigSecurityTest {

    @TempDir
    static Path tempFrontend;

    @DynamicPropertySource
    static void spaProperties(DynamicPropertyRegistry registry) throws Exception {
        // Create a minimal index.html for CSP hash computation.
        Path sandboxDir = tempFrontend.resolve("_sandbox");
        Files.createDirectories(sandboxDir);
        Files.writeString(tempFrontend.resolve("index.html"),
                "<html><head><script>boot();</script></head><body></body></html>");
        Files.writeString(sandboxDir.resolve("runtime.html"),
                "<!doctype html><html><head></head><body><script>/* sandbox */</script></body></html>");

        registry.add("nyravio.spa.enabled", () -> "true");
        registry.add("nyravio.spa.frontend-dir", () -> tempFrontend.toString());
    }

    @Autowired
    private WebApplicationContext context;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(context)
                .apply(springSecurity())
                .build();
    }

    // --- Sandbox runtime CSP ---

    @Test
    void sandboxRuntimeReturnsCSPWithSandboxDirective() throws Exception {
        var result = mockMvc.perform(get("/_sandbox/runtime.html"))
                .andExpect(status().isOk())
                .andReturn();

        String csp = result.getResponse().getHeader("Content-Security-Policy");
        assertThat(csp)
                .isNotNull()
                .contains("sandbox allow-scripts")
                .contains("connect-src 'none'")
                .contains("form-action 'none'")
                .contains("frame-ancestors 'self'")
                .contains("base-uri 'none'");
    }

    @Test
    void sandboxRuntimeAllowsIframingFromSameOrigin() throws Exception {
        var result = mockMvc.perform(get("/_sandbox/runtime.html"))
                .andExpect(status().isOk())
                .andReturn();

        // X-Frame-Options: SAMEORIGIN — allows same-origin iframing
        String xfo = result.getResponse().getHeader("X-Frame-Options");
        assertThat(xfo).isEqualToIgnoringCase("SAMEORIGIN");
    }

    @Test
    void sandboxRuntimeCSPIncludesUnsafeEvalForFrameworks() throws Exception {
        var result = mockMvc.perform(get("/_sandbox/runtime.html"))
                .andExpect(status().isOk())
                .andReturn();

        String csp = result.getResponse().getHeader("Content-Security-Policy");
        // unsafe-eval justified for React JSX (Babel), Vue templates, new Function()
        assertThat(csp).contains("'unsafe-eval'");
    }

    // --- Security chain restriction ---

    @Test
    void sandboxChainOnlyMatchesExactRuntimePath() throws Exception {
        // A different path under /_sandbox/ should NOT get the sandbox CSP.
        // It falls through to the SPA chain which has stricter policies.
        var result = mockMvc.perform(get("/_sandbox/evil.html"))
                .andReturn();

        String csp = result.getResponse().getHeader("Content-Security-Policy");
        // Should get the SPA CSP (no sandbox directive), not the sandbox CSP
        if (csp != null) {
            assertThat(csp).doesNotContain("sandbox allow-scripts");
        }
    }

    // --- SPA chain CSP consistency ---

    @Test
    void spaChainDeniesIframing() throws Exception {
        var result = mockMvc.perform(get("/"))
                .andReturn();

        // SPA pages must not be iframeable
        String xfo = result.getResponse().getHeader("X-Frame-Options");
        assertThat(xfo).isEqualToIgnoringCase("DENY");

        String csp = result.getResponse().getHeader("Content-Security-Policy");
        assertThat(csp)
                .isNotNull()
                .contains("frame-ancestors 'none'");
    }

    @Test
    void spaChainCSPIncludesScriptHashes() throws Exception {
        var result = mockMvc.perform(get("/"))
                .andReturn();

        String csp = result.getResponse().getHeader("Content-Security-Policy");
        assertThat(csp)
                .isNotNull()
                // Should contain SHA-256 hash of "boot();" from the test index.html
                .contains("'sha256-");
    }

    @Test
    void spaChainCSPDoesNotHaveSandboxDirective() throws Exception {
        var result = mockMvc.perform(get("/"))
                .andReturn();

        String csp = result.getResponse().getHeader("Content-Security-Policy");
        assertThat(csp)
                .isNotNull()
                .doesNotContain("sandbox");
    }

    // --- Production startup contract ---

    @Test
    void sandboxCSPConstantContainsAllRequiredDirectives() {
        // Unit-level verification of the CSP string
        assertThat(SpaWebConfig.SANDBOX_CSP)
                .contains("sandbox allow-scripts")
                .contains("default-src 'none'")
                .contains("script-src")
                .contains("connect-src 'none'")
                .contains("form-action 'none'")
                .contains("object-src 'none'")
                .contains("frame-src 'none'")
                .contains("frame-ancestors 'self'")
                .contains("base-uri 'none'");
    }

    @Test
    void startupFailsWhenIndexHtmlMissing(@TempDir Path emptyDir) {
        assertThatThrownBy(() ->
                new SpaWebConfig(emptyDir.toString()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("index.html")
                .hasMessageContaining("not found");
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.EnumSource(value = jakarta.servlet.DispatcherType.class,
            names = {"ERROR", "INCLUDE"})
    void committedStreamErrorDispatchCannotRenderASecondResponse(jakarta.servlet.DispatcherType type) throws Exception {
        var chain = context.getBean("springSecurityFilterChain", jakarta.servlet.Filter.class);
        var request = new org.springframework.mock.web.MockHttpServletRequest("GET", "/api/events/stream");
        request.setServletPath("/api/events/stream");
        request.setAttribute(jakarta.servlet.RequestDispatcher.INCLUDE_REQUEST_URI, "/error");
        request.setDispatcherType(type);
        request.setAttribute(jakarta.servlet.RequestDispatcher.ERROR_REQUEST_URI, "/api/events/stream");
        request.setAttribute(jakarta.servlet.RequestDispatcher.ERROR_EXCEPTION, new java.io.IOException("broken pipe"));
        var response = new org.springframework.mock.web.MockHttpServletResponse();
        response.setContentType("text/event-stream;charset=UTF-8");
        response.getWriter().write("data: event\n\n");
        response.flushBuffer();
        chain.doFilter(request, response, (req, res) -> {
            throw new AssertionError("Committed stream reached error renderer");
        });
        assertThat(response.getContentAsString()).isEqualTo("data: event\n\n");
    }

    @Test
    void uncommittedStreamErrorsAndDirectRequestsStillRequireAuthentication() throws Exception {
        for (var dispatch : java.util.List.of(jakarta.servlet.DispatcherType.ERROR,
                jakarta.servlet.DispatcherType.INCLUDE, jakarta.servlet.DispatcherType.ASYNC,
                jakarta.servlet.DispatcherType.REQUEST)) {
            mockMvc.perform(get("/api/events/stream").with(request -> {
                request.setDispatcherType(dispatch);
                request.setAttribute(jakarta.servlet.RequestDispatcher.ERROR_REQUEST_URI, "/api/events/stream");
                request.setAttribute(jakarta.servlet.RequestDispatcher.INCLUDE_REQUEST_URI, "/error");
                return request;
            })).andExpect(status().isUnauthorized());
        }
    }

    @Test
    void shellAndCspRemainPairedWhileReplacementAssetsAreStaged() throws Exception {
        Path index = tempFrontend.resolve("index.html");
        String original = Files.readString(index);
        try {
            Files.writeString(index, "<script>replacement();</script>");
            for (String path : java.util.List.of("/index.html", "/chat/example")) {
                var response = mockMvc.perform(get(path)).andExpect(status().isOk()).andReturn().getResponse();
                assertThat(response.getContentAsString()).isEqualTo(original);
                assertThat(response.getHeader("Cache-Control")).contains("no-store");
                assertThat(response.getHeader("Content-Security-Policy"))
                        .contains(SpaWebConfig.computeScriptHashes(original).getFirst());
            }
        } finally {
            Files.writeString(index, original);
        }
    }
}
