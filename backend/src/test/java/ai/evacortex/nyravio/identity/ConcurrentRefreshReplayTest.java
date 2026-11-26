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
package ai.evacortex.nyravio.identity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Regression test for P1: concurrent refresh token replay.
 *
 * <p>Before the CAS-based rotation fix, two concurrent requests presenting
 * the same refresh token could both succeed, issuing two distinct token pairs
 * for the same session. The fix uses an atomic UPDATE ... WHERE refreshTokenJti = :old
 * so that exactly one of the concurrent requests wins the rotation and the other
 * gets a 401.
 */
@SpringBootTest
@ActiveProfiles("test")
class ConcurrentRefreshReplayTest {

    @Autowired private WebApplicationContext context;
    @Autowired private UserRepository userRepository;
    @Autowired private PasswordService passwordService;
    @Autowired private ObjectMapper objectMapper;
    @Autowired private SessionRepository sessionRepository;
    @Autowired private TokenRevocationRepository revocationRepository;
    @Autowired private TokenRevocationCacheService revocationCache;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(context)
                .apply(springSecurity())
                .defaultRequest(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/").header("X-Requested-With", "Nyravio"))
                .build();

        User user = new User("test-tenant", "replay@example.com", "Replay Test",
                passwordService.hash("replayPass123A"), Role.USER);
        userRepository.save(user);
    }

    @AfterEach
    void tearDown() {
        sessionRepository.deleteAll();
        revocationRepository.deleteAll();
        userRepository.deleteAll();
        revocationCache.invalidate();
    }

    /**
     * Fire N concurrent refresh requests with the same token. Exactly one
     * must succeed (200) and the rest must be rejected (401). This validates
     * the atomic CAS rotation prevents double-issue.
     */
    @Test
    void concurrentRefreshWithSameTokenAllowsExactlyOneSuccess() throws Exception {
        MvcResult loginResult = mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email":"replay@example.com","password":"replayPass123A"}
                                """))
                .andExpect(status().isOk())
                .andReturn();

        JsonNode loginBody = objectMapper.readTree(loginResult.getResponse().getContentAsString());
        String refreshToken = loginBody.get("refreshToken").stringValue();

        int threadCount = 5;
        CyclicBarrier barrier = new CyclicBarrier(threadCount);
        ExecutorService executor = Executors.newFixedThreadPool(threadCount);
        AtomicInteger successes = new AtomicInteger(0);
        AtomicInteger rejections = new AtomicInteger(0);

        @SuppressWarnings("unchecked")
        Future<Void>[] futures = new Future[threadCount];
        for (int i = 0; i < threadCount; i++) {
            futures[i] = executor.submit(() -> {
                barrier.await();
                MvcResult result = mockMvc.perform(post("/api/auth/refresh")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"refreshToken\":\"" + refreshToken + "\"}"))
                        .andReturn();

                int status = result.getResponse().getStatus();
                if (status == 200) {
                    successes.incrementAndGet();
                } else if (status == 401) {
                    rejections.incrementAndGet();
                }
                return null;
            });
        }

        for (Future<Void> f : futures) {
            f.get();
        }
        executor.shutdown();

        assertThat(successes.get())
                .describedAs("Exactly one concurrent refresh must succeed (CAS rotation)")
                .isEqualTo(1);
        assertThat(rejections.get())
                .describedAs("All other concurrent refreshes must be rejected")
                .isEqualTo(threadCount - 1);
    }
}
