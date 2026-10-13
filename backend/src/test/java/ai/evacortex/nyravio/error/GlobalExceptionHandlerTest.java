/*
 * Copyright 2026 Aleksandr Listopad
 * SPDX-License-Identifier: Apache-2.0
 */
package ai.evacortex.nyravio.error;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

@SpringBootTest
@ActiveProfiles("test")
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
}
