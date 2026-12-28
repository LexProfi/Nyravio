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
import static org.awaitility.Awaitility.await;

import ai.evacortex.nyravio.event.ConnectionRegistry;
import jakarta.servlet.AsyncContext;
import jakarta.servlet.Filter;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.Socket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.UUID;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;
import org.apache.catalina.core.AsyncContextImpl;
import org.apache.tomcat.util.net.AbstractEndpoint;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.tomcat.TomcatWebServer;
import org.springframework.boot.web.server.context.WebServerApplicationContext;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.util.ReflectionTestUtils;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"nyravio.realtime.heartbeat-interval-seconds=1", "server.shutdown=immediate"})
@ActiveProfiles("test")
@ExtendWith(OutputCaptureExtension.class)
class RealtimeDispatchTest {
    @TestConfiguration
    static class Transport {
        @Bean
        BlockingQueue<AsyncContext> streams() {
            return new LinkedBlockingQueue<>();
        }

        @Bean
        FilterRegistrationBean<Filter> observe(
                BlockingQueue<AsyncContext> streams) {
            var bean = new FilterRegistrationBean<Filter>();
            bean.setOrder(Integer.MIN_VALUE + 1);
            bean.setFilter((request, response, chain) -> {
                chain.doFilter(request, response);
                if (request.isAsyncStarted()) streams.add(request.getAsyncContext());
            });
            bean.addUrlPatterns("/api/events/stream");
            return bean;
        }
    }

    @Autowired BlockingQueue<AsyncContext> streams;
    @LocalServerPort int port;
    @Autowired WebServerApplicationContext server;
    @Autowired TokenService tokens;
    @Autowired UserRepository users;
    @Autowired ConnectionRegistry registry;
    @Autowired tools.jackson.databind.ObjectMapper mapper;
    @Autowired SessionService sessions;
    @Autowired SessionRepository sessionRepository;

    @Test
    void closingOneTabReturnsOnlyItsQuotaAndAllowsRepeatedNavigation() throws Exception {
        String tenant = "test-tenant";
        var user = users.save(new User(tenant, "quota@example.org", "Quota", "unused", Role.USER));
        String session = UUID.randomUUID().toString();
        var pair = tokens.issueTokens(user.getId(), tenant, Role.USER, 0, session);
        sessions.createSession(session, user.getId(), tenant, pair.refreshJti(), pair.accessJti(),
                "test", "127.0.0.1", pair.refreshExpiresAt());
        var client = HttpClient.newHttpClient();
        try {
            String endpoint = "http://127.0.0.1:" + port + "/api/events/stream";
            var get = HttpRequest.newBuilder(URI.create(endpoint))
                    .header("Authorization", "Bearer " + pair.accessToken()).build();
            var anonymous = HttpRequest.newBuilder(URI.create(endpoint)).build();
            assertThat(client.send(anonymous, HttpResponse.BodyHandlers.discarding()).statusCode()).isEqualTo(401);
            var lines = HttpResponse.BodyHandlers.ofLines();
            var tabs = new ArrayDeque<HttpResponse<Stream<String>>>();
            for (int i = 0; i < 3; i++) {
                var tab = client.send(get, lines);
                assertThat(tab.statusCode()).isEqualTo(200);
                tabs.add(tab);
            }
            assertThat(client.send(get, HttpResponse.BodyHandlers.discarding()).statusCode()).isEqualTo(429);
            for (int i = 0; i < 6; i++) {
                var tab = tabs.remove();
                try (var body = tab.body()) {
                    String data = body.filter(line -> line.startsWith("data:")).findFirst().orElseThrow();
                    String id = mapper.readTree(data.substring("data:".length())).path("connectionId").asString();
                    assertThat(id).isNotBlank();
                    var close = HttpRequest.newBuilder(URI.create(endpoint + "/" + id))
                            .header("Authorization", "Bearer " + pair.accessToken()).DELETE();
                    var discard = HttpResponse.BodyHandlers.discarding();
                    assertThat(client.send(close.build(), discard).statusCode()).isEqualTo(403);
                    close.header("X-Requested-With", "Nyravio");
                    assertThat(client.send(close.build(), discard).statusCode()).isEqualTo(204);
                    assertThat(client.send(close.build(), discard).statusCode()).isEqualTo(204);
                    assertThat(registry.getByUser(tenant, user.getId())).hasSize(2)
                            .noneMatch(entry -> entry.connectionId().equals(id));
                }
                var replacement = client.send(get, lines);
                assertThat(replacement.statusCode()).isEqualTo(200);
                tabs.add(replacement);
            }
            registry.disconnectBySession(tenant, session);
            tabs.forEach(tab -> tab.body().close());
            assertThat(registry.countByUser(tenant, user.getId())).isZero();
            sessionRepository.deleteById(session);
            assertThat(client.send(get, lines).statusCode()).isEqualTo(401);
        } finally {
            registry.disconnectBySession(tenant, session);
            client.shutdownNow();
            sessionRepository.deleteById(session);
            users.delete(user);
        }
    }

    private void injectTransportError(AsyncContextImpl async, Socket client) throws InterruptedException {
        // Tomcat's SocketProcessorBase holds this lock while dispatching a
        // transport failure. Injecting outside it races request recycling
        // while setErrorState is still checking the error-page outcome.
        var tomcat = ((TomcatWebServer) server.getWebServer()).getTomcat();
        var protocol = tomcat.getConnector().getProtocolHandler();
        AbstractEndpoint<?, ?> endpoint = ReflectionTestUtils.invokeMethod(protocol, "getEndpoint");
        assertThat(endpoint).isNotNull();
        var connection = endpoint.getConnections().stream()
                .filter(socket -> socket.getRemotePort() == client.getLocalPort())
                .findFirst().orElseThrow();
        var lock = connection.getLock();
        assertThat(lock.tryLock(5, TimeUnit.SECONDS)).isTrue();
        try {
            async.setErrorState(new IOException("Connection reset by peer"), false);
        } finally {
            lock.unlock();
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void terminalDispatchReleasesQuotaWithoutRenderingAnErrorPage(
            boolean transportError, CapturedOutput output) throws Exception {
        streams.clear();
        String tenant = "test-tenant";
        var user = users.save(new User(tenant, "stream@example.org", "Stream", "unused", Role.USER));
        try {
            var token = tokens.issueTokens(user.getId(), tenant, Role.USER, 0);
            try (var socket = new Socket("127.0.0.1", port)) {
                socket.setSoTimeout(5000);
                socket.setSoLinger(true, 0);
                socket.getOutputStream().write(("GET /api/events/stream HTTP/1.1\r\nHost: localhost\r\n"
                        + "Accept: text/event-stream\r\nAuthorization: Bearer " + token.accessToken()
                        + "\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
                var input = new BufferedReader(new InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8));
                assertThat(input.readLine()).startsWith("HTTP/1.1 200");
                assertThat(input.lines().anyMatch(line -> line.contains("system.connected"))).isTrue();
                assertThat(registry.countByUser(tenant, user.getId())).isOne();
                var async = (AsyncContextImpl) streams.poll(5, TimeUnit.SECONDS);
                assertThat(async).isNotNull();
                if (transportError) {
                    injectTransportError(async, socket);
                } else {
                    async.complete();
                }
                await().atMost(Duration.ofSeconds(8)).until(() -> registry.countByUser(tenant, user.getId()) == 0);
            }
            assertThat(output.getAll()).doesNotContain("AuthorizationDeniedException", "response is already committed");
        } finally {
            users.delete(user);
        }
    }
}
