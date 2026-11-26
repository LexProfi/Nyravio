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
package ai.evacortex.nyravio.observability;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ai.evacortex.nyravio.identity.SessionRepository;
import ai.evacortex.nyravio.identity.TokenRevocationRepository;
import ai.evacortex.nyravio.identity.UserRepository;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Tags;
import io.micrometer.core.instrument.Timer;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.AfterEach;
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
class RequestObservabilityFilterTest {

    @Autowired private WebApplicationContext context;
    @Autowired private MeterRegistry meterRegistry;
    @Autowired private UserRepository userRepository;
    @Autowired private SessionRepository sessionRepository;
    @Autowired private TokenRevocationRepository revocationRepository;
    @Autowired private RequestObservabilityFilter observabilityFilter;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(context)
                .apply(springSecurity())
                .defaultRequest(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/").header("X-Requested-With", "Nyravio"))
                .addFilter(observabilityFilter)
                .build();
    }

    @AfterEach
    void tearDown() {
        sessionRepository.deleteAll();
        revocationRepository.deleteAll();
        userRepository.deleteAll();
    }

    @Test
    void filterRecordsMetricsForHealthEndpoints() throws Exception {
        mockMvc.perform(get("/health/live"))
                .andExpect(status().isOk());

        Counter counter = meterRegistry.find("nyravio.requests.total")
                .tag("group", "health")
                .tag("method", "GET")
                .tag("status", "200")
                .counter();
        assertThat(counter).isNotNull();
        assertThat(counter.count()).isGreaterThanOrEqualTo(1.0);

        Timer timer = meterRegistry.find("nyravio.requests.duration")
                .tag("group", "health")
                .tag("method", "GET")
                .timer();
        assertThat(timer).isNotNull();
        assertThat(timer.count()).isGreaterThanOrEqualTo(1);
    }

    @Test
    void filterRecordsMetricsForAuthEndpoints() throws Exception {
        mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"nonexistent@test.com\",\"password\":\"wrong\"}"))
                .andExpect(status().isUnauthorized());

        Counter counter = meterRegistry.find("nyravio.requests.total")
                .tag("group", "auth")
                .tag("method", "POST")
                .counter();
        assertThat(counter).isNotNull();
        assertThat(counter.count()).isGreaterThanOrEqualTo(1.0);
    }

    @Test
    void filterHashesUserIdDeterministically() {
        String hash1 = RequestObservabilityFilter.hashUserId("user-123");
        String hash2 = RequestObservabilityFilter.hashUserId("user-123");
        assertThat(hash1).isEqualTo(hash2);
        assertThat(hash1).hasSize(16);
        assertThat(hash1).doesNotContain("user-123");
    }

    @Test
    void filterHashesNullUserAsAnonymous() {
        assertThat(RequestObservabilityFilter.hashUserId(null)).isEqualTo("anonymous");
        assertThat(RequestObservabilityFilter.hashUserId("")).isEqualTo("anonymous");
    }

    @Test
    void inFlightGaugeReturnsToZeroAfterRequest() throws Exception {
        mockMvc.perform(get("/health/live"))
                .andExpect(status().isOk());

        assertThat(meterRegistry.find("nyravio.requests.in.flight").gauge())
                .isNotNull()
                .satisfies(gauge -> assertThat(gauge.value()).isEqualTo(0.0));
    }

    @Test
    void resolveTenantTagsIncludesTenantBelowThreshold() {
        ObservabilityProperties props = new ObservabilityProperties("nyravio", 0.1, null, 2, "test");
        MetricsConfig config = new MetricsConfig(props);
        RequestObservabilityFilter filter = new RequestObservabilityFilter(
                new SimpleMeterRegistry(), config, props);

        Tags t1 = filter.resolveTenantTags("tenant-a");
        Tags t2 = filter.resolveTenantTags("tenant-b");

        assertThat(t1).isEqualTo(Tags.of("tenant", "tenant-a"));
        assertThat(t2).isEqualTo(Tags.of("tenant", "tenant-b"));
    }

    @Test
    void resolveTenantTagsExcludesNewTenantsAboveThreshold() {
        ObservabilityProperties props = new ObservabilityProperties("nyravio", 0.1, null, 2, "test");
        MetricsConfig config = new MetricsConfig(props);
        RequestObservabilityFilter filter = new RequestObservabilityFilter(
                new SimpleMeterRegistry(), config, props);

        filter.resolveTenantTags("tenant-a");
        filter.resolveTenantTags("tenant-b");
        Tags overThreshold = filter.resolveTenantTags("tenant-c");

        assertThat(overThreshold).isEqualTo(Tags.empty());
    }

    @Test
    void resolveTenantTagsAllowsExistingTenantsAboveThreshold() {
        ObservabilityProperties props = new ObservabilityProperties("nyravio", 0.1, null, 2, "test");
        MetricsConfig config = new MetricsConfig(props);
        RequestObservabilityFilter filter = new RequestObservabilityFilter(
                new SimpleMeterRegistry(), config, props);

        filter.resolveTenantTags("tenant-a");
        filter.resolveTenantTags("tenant-b");
        Tags existing = filter.resolveTenantTags("tenant-a");

        assertThat(existing).isEqualTo(Tags.of("tenant", "tenant-a"));
    }

    @Test
    void resolveTenantTagsReturnsEmptyForNullOrEmpty() {
        ObservabilityProperties props = new ObservabilityProperties("nyravio", 0.1, null, 100, "test");
        MetricsConfig config = new MetricsConfig(props);
        RequestObservabilityFilter filter = new RequestObservabilityFilter(
                new SimpleMeterRegistry(), config, props);

        assertThat(filter.resolveTenantTags(null)).isEqualTo(Tags.empty());
        assertThat(filter.resolveTenantTags("")).isEqualTo(Tags.empty());
    }
}
