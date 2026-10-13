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
package ai.evacortex.nyravio.error;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.context.WebApplicationContext;

@SpringBootTest
@ActiveProfiles("test")
@Import(GlobalExceptionHandlerTest.TestExceptionController.class)
class GlobalExceptionHandlerTest {

    @Autowired
    private WebApplicationContext context;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(context)
                .addFilter(new CorrelationFilter())
                .build();
    }

    // ----- 404 Not Found -----

    @Test
    void notFoundReturnsCanonicalShape() throws Exception {
        mockMvc.perform(get("/nonexistent/path"))
                .andExpect(status().isNotFound())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.status").value(404))
                .andExpect(jsonPath("$.error").value("Not Found"))
                .andExpect(jsonPath("$.message").exists())
                .andExpect(jsonPath("$.path").value("/nonexistent/path"))
                .andExpect(jsonPath("$.correlationId").exists())
                .andExpect(jsonPath("$.timestamp").exists());
    }

    // ----- Correlation ID -----

    @Test
    void correlationIdIsEchoedInResponseHeader() throws Exception {
        String testCorrelation = "test-correlation-123";
        mockMvc.perform(get("/nonexistent/path")
                        .header("X-Correlation-Id", testCorrelation))
                .andExpect(status().isNotFound())
                .andExpect(header().string("X-Correlation-Id", testCorrelation))
                .andExpect(jsonPath("$.correlationId").value(testCorrelation));
    }

    @Test
    void correlationIdIsGeneratedWhenNotProvided() throws Exception {
        mockMvc.perform(get("/nonexistent/path"))
                .andExpect(status().isNotFound())
                .andExpect(header().exists("X-Correlation-Id"))
                .andExpect(jsonPath("$.correlationId").isNotEmpty());
    }

    @Test
    void malformedCorrelationIdIsReplaced() throws Exception {
        mockMvc.perform(get("/nonexistent/path")
                        .header("X-Correlation-Id", "evil\ninjection"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.correlationId").isNotEmpty())
                .andExpect(result -> {
                    String id = result.getResponse().getHeader("X-Correlation-Id");
                    assert id != null && !id.contains("\n");
                });
    }

    @Test
    void oversizedCorrelationIdIsReplaced() throws Exception {
        String longId = "a".repeat(200);
        mockMvc.perform(get("/nonexistent/path")
                        .header("X-Correlation-Id", longId))
                .andExpect(status().isNotFound())
                .andExpect(result -> {
                    String id = result.getResponse().getHeader("X-Correlation-Id");
                    assert id != null && id.length() <= 128;
                });
    }

    // ----- Null fields -----

    @Test
    void fieldErrorsAbsentForNonValidationErrors() throws Exception {
        mockMvc.perform(get("/nonexistent/path"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.fieldErrors").doesNotExist());
    }

    @Test
    void retryAfterAbsentForNonRateLimitErrors() throws Exception {
        mockMvc.perform(get("/nonexistent/path"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.retryAfter").doesNotExist());
    }

    // ----- NyravioException subclasses -----

    @Test
    void entityNotFoundReturns404() throws Exception {
        mockMvc.perform(get("/test/entity-not-found"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.status").value(404))
                .andExpect(jsonPath("$.message").value("Widget not found: 42"));
    }

    @Test
    void conflictReturns409() throws Exception {
        mockMvc.perform(get("/test/conflict"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.status").value(409))
                .andExpect(jsonPath("$.error").value("Conflict"));
    }

    @Test
    void rateLimitReturns429WithRetryAfter() throws Exception {
        mockMvc.perform(get("/test/rate-limit"))
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.status").value(429))
                .andExpect(jsonPath("$.retryAfter").value(60));
    }

    @Test
    void tenantResolutionReturns400() throws Exception {
        mockMvc.perform(get("/test/tenant-error"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400));
    }

    // ----- Validation errors -----

    @Test
    void validationErrorReturns400WithFieldErrors() throws Exception {
        mockMvc.perform(post("/test/validate")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"\",\"password\":\"x\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.message").value("Validation failed"))
                .andExpect(jsonPath("$.fieldErrors").isArray())
                .andExpect(jsonPath("$.fieldErrors.length()").value(2));
    }

    @Test
    void passwordFieldValueIsRedactedInValidationError() throws Exception {
        mockMvc.perform(post("/test/validate")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"ok-name\",\"password\":\"x\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.fieldErrors[0].field").value("password"))
                .andExpect(jsonPath("$.fieldErrors[0].rejectedValue").value("***"));
    }

    // ----- Catch-all 500 -----

    @Test
    void unexpectedExceptionReturns500WithGenericMessage() throws Exception {
        mockMvc.perform(get("/test/unexpected"))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.status").value(500))
                .andExpect(jsonPath("$.message").value("An unexpected error occurred"))
                .andExpect(jsonPath("$.correlationId").exists());
    }

    // ----- Test controller that triggers various exceptions -----

    @RestController
    static class TestExceptionController {

        @GetMapping("/test/entity-not-found")
        void entityNotFound() {
            throw new EntityNotFoundException("Widget", 42);
        }

        @GetMapping("/test/conflict")
        void conflict() {
            throw new ConflictException("Resource already exists");
        }

        @GetMapping("/test/rate-limit")
        void rateLimit() {
            throw new RateLimitException("Too many requests", 60);
        }

        @GetMapping("/test/tenant-error")
        void tenantError() {
            throw new TenantResolutionException("Bad tenant");
        }

        @GetMapping("/test/unexpected")
        void unexpected() {
            throw new RuntimeException("something broke");
        }

        @PostMapping("/test/validate")
        void validate(@Valid @RequestBody TestDto dto) {
            // validation triggers before this runs
        }
    }

    record TestDto(
            @NotBlank String name,
            @Size(min = 8, message = "Password must be at least 8 characters") String password) {}
}
