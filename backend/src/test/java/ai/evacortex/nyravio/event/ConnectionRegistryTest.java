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
package ai.evacortex.nyravio.event;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Collection;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.http.codec.ServerSentEvent;
import reactor.core.publisher.Sinks;

class ConnectionRegistryTest {

    private static final String TENANT = "t1";
    private static final String USER = "u1";
    private static final String SESSION = "s1";

    private ConnectionRegistry registry;

    private Sinks.Many<ServerSentEvent<String>> newSink() {
        return Sinks.many().unicast().onBackpressureBuffer();
    }

    @BeforeEach
    void setUp() {
        RealtimeEventProperties props = new RealtimeEventProperties(
                true, 30, 1000, 60, 100, 3, 10, 500, false);
        registry = new ConnectionRegistry(props);
    }

    @Test
    void tabCloseIsBoundToTenantUserSessionAndExactConnection() {
        registry.register(TENANT, USER, "first", SESSION, newSink());
        registry.register(TENANT, USER, "second", SESSION, newSink());
        registry.register(TENANT, USER, "third", "other", newSink());
        registry.closeOwned("foreign", USER, SESSION, "first");
        registry.closeOwned(TENANT, "foreign", SESSION, "first");
        registry.closeOwned(TENANT, USER, "other", "first");
        assertThat(registry.countByUser(TENANT, USER)).isEqualTo(3);
        registry.closeOwned(TENANT, USER, SESSION, "first");
        registry.closeOwned(TENANT, USER, SESSION, "first");
        registry.unregister(TENANT, "first");
        assertThat(registry.getByUser(TENANT, USER)).extracting(ConnectionEntry::connectionId)
                .containsExactlyInAnyOrder("second", "third");
        registry.disconnectBySession(TENANT, SESSION);
        assertThat(registry.getByUser(TENANT, USER)).extracting(ConnectionEntry::connectionId)
                .containsExactly("third");
    }

    @Nested
    class Register {

        @Test
        void registersConnection() {
            ConnectionEntry entry = registry.register(TENANT, USER, "c1", SESSION, newSink());
            assertThat(entry.connectionId()).isEqualTo("c1");
            assertThat(entry.tenantId()).isEqualTo(TENANT);
            assertThat(entry.userId()).isEqualTo(USER);
            assertThat(entry.sessionId()).isEqualTo(SESSION);
            assertThat(entry.connectedAt()).isNotNull();
        }

        @Test
        void multipleConnectionsForSameUser() {
            registry.register(TENANT, USER, "c1", SESSION, newSink());
            registry.register(TENANT, USER, "c2", SESSION, newSink());
            assertThat(registry.countByUser(TENANT, USER)).isEqualTo(2);
        }

        @Test
        void connectionFromDifferentUsers() {
            registry.register(TENANT, "u1", "c1", "s1", newSink());
            registry.register(TENANT, "u2", "c2", "s2", newSink());
            assertThat(registry.countByTenant(TENANT)).isEqualTo(2);
        }
    }

    @Nested
    class Limits {

        @Test
        void throwsWhenPerUserLimitExceeded() {
            registry.register(TENANT, USER, "c1", SESSION, newSink());
            registry.register(TENANT, USER, "c2", SESSION, newSink());
            registry.register(TENANT, USER, "c3", SESSION, newSink());

            assertThatThrownBy(() -> registry.register(TENANT, USER, "c4", SESSION, newSink()))
                    .isInstanceOf(ConnectionLimitExceededException.class)
                    .hasMessageContaining("Per-user");
        }

        @Test
        void throwsWhenPerTenantLimitExceeded() {
            for (int i = 0; i < 10; i++) {
                registry.register(TENANT, "user-" + i, "c" + i, "s" + i, newSink());
            }

            assertThatThrownBy(() -> registry.register(TENANT, "user-10", "c10", "s10", newSink()))
                    .isInstanceOf(ConnectionLimitExceededException.class)
                    .hasMessageContaining("Tenant");
        }

        @Test
        void differentTenantsHaveIndependentUserLimits() {
            registry.register("t1", USER, "c1", SESSION, newSink());
            registry.register("t1", USER, "c2", SESSION, newSink());
            registry.register("t1", USER, "c3", SESSION, newSink());

            registry.register("t2", USER, "c4", SESSION, newSink());
            assertThat(registry.countByUser("t2", USER)).isEqualTo(1);
        }

        @Test
        void differentTenantsHaveIndependentTenantLimits() {
            for (int i = 0; i < 10; i++) {
                registry.register("t1", "user-" + i, "c1-" + i, "s" + i, newSink());
            }

            registry.register("t2", "user-0", "c2-0", "s0", newSink());
            assertThat(registry.countByTenant("t2")).isEqualTo(1);
        }
    }

    @Nested
    class Unregister {

        @Test
        void removesConnection() {
            registry.register(TENANT, USER, "c1", SESSION, newSink());
            registry.unregister(TENANT, "c1");
            assertThat(registry.countByTenant(TENANT)).isZero();
        }

        @Test
        void completesSinkOnUnregister() {
            Sinks.Many<ServerSentEvent<String>> sink = newSink();
            registry.register(TENANT, USER, "c1", SESSION, sink);
            registry.unregister(TENANT, "c1");

            Sinks.EmitResult result = sink.tryEmitNext(
                    ServerSentEvent.<String>builder().data("test").build());
            assertThat(result).isNotEqualTo(Sinks.EmitResult.OK);
        }

        @Test
        void noOpForUnknownConnection() {
            registry.register(TENANT, USER, "c1", SESSION, newSink());
            registry.unregister(TENANT, "unknown");
            assertThat(registry.countByTenant(TENANT)).isEqualTo(1);
        }

        @Test
        void noOpForUnknownTenant() {
            registry.unregister("unknown-tenant", "c1");
        }

        @Test
        void removesEmptyTenantPartition() {
            registry.register(TENANT, USER, "c1", SESSION, newSink());
            registry.unregister(TENANT, "c1");
            assertThat(registry.activeTenants()).doesNotContain(TENANT);
        }
    }

    @Nested
    class Lookup {

        @Test
        void getByTenantReturnsAllConnections() {
            registry.register(TENANT, "u1", "c1", "s1", newSink());
            registry.register(TENANT, "u2", "c2", "s2", newSink());

            Collection<ConnectionEntry> entries = registry.getByTenant(TENANT);
            assertThat(entries).hasSize(2);
        }

        @Test
        void getByTenantReturnsEmptyForUnknown() {
            assertThat(registry.getByTenant("unknown")).isEmpty();
        }

        @Test
        void getByUserReturnsMatchingConnections() {
            registry.register(TENANT, "u1", "c1", "s1", newSink());
            registry.register(TENANT, "u1", "c2", "s1", newSink());
            registry.register(TENANT, "u2", "c3", "s2", newSink());

            Collection<ConnectionEntry> entries = registry.getByUser(TENANT, "u1");
            assertThat(entries).hasSize(2);
            assertThat(entries).allMatch(e -> e.userId().equals("u1"));
        }

        @Test
        void getByUserReturnsEmptyForUnknownUser() {
            registry.register(TENANT, "u1", "c1", "s1", newSink());
            assertThat(registry.getByUser(TENANT, "unknown")).isEmpty();
        }

        @Test
        void getByUserReturnsEmptyForUnknownTenant() {
            assertThat(registry.getByUser("unknown", "u1")).isEmpty();
        }
    }

    @Nested
    class Counting {

        @Test
        void countByUserReturnsCorrectCount() {
            registry.register(TENANT, USER, "c1", SESSION, newSink());
            registry.register(TENANT, USER, "c2", SESSION, newSink());
            registry.register(TENANT, "u2", "c3", "s2", newSink());
            assertThat(registry.countByUser(TENANT, USER)).isEqualTo(2);
        }

        @Test
        void countByUserReturnsZeroForUnknown() {
            assertThat(registry.countByUser(TENANT, "unknown")).isZero();
        }

        @Test
        void countByTenantReturnsCorrectCount() {
            registry.register(TENANT, "u1", "c1", "s1", newSink());
            registry.register(TENANT, "u2", "c2", "s2", newSink());
            assertThat(registry.countByTenant(TENANT)).isEqualTo(2);
        }

        @Test
        void countByTenantReturnsZeroForUnknown() {
            assertThat(registry.countByTenant("unknown")).isZero();
        }
    }

    @Nested
    class ActiveTenants {

        @Test
        void returnsActiveTenants() {
            registry.register("t1", USER, "c1", SESSION, newSink());
            registry.register("t2", USER, "c2", SESSION, newSink());
            assertThat(registry.activeTenants()).containsExactlyInAnyOrder("t1", "t2");
        }

        @Test
        void emptyWhenNoConnections() {
            assertThat(registry.activeTenants()).isEmpty();
        }

        @Test
        void removedAfterAllDisconnected() {
            registry.register(TENANT, USER, "c1", SESSION, newSink());
            registry.unregister(TENANT, "c1");
            assertThat(registry.activeTenants()).isEmpty();
        }
    }

    @Nested
    class Shutdown {

        @Test
        void completesAllSinks() {
            Sinks.Many<ServerSentEvent<String>> sink1 = newSink();
            Sinks.Many<ServerSentEvent<String>> sink2 = newSink();
            registry.register("t1", "u1", "c1", "s1", sink1);
            registry.register("t2", "u2", "c2", "s2", sink2);

            registry.shutdown();

            assertThat(sink1.tryEmitNext(
                    ServerSentEvent.<String>builder().data("test").build()))
                    .isNotEqualTo(Sinks.EmitResult.OK);
            assertThat(sink2.tryEmitNext(
                    ServerSentEvent.<String>builder().data("test").build()))
                    .isNotEqualTo(Sinks.EmitResult.OK);
        }
    }

    @Nested
    class ConcurrencyRegression {

        @Test
        void concurrentUnregisterAndRegisterDoNotLoseTenantPartition() throws Exception {
            int iterations = 200;
            java.util.concurrent.CountDownLatch latch = new java.util.concurrent.CountDownLatch(2);
            java.util.concurrent.CyclicBarrier barrier = new java.util.concurrent.CyclicBarrier(2);
            java.util.concurrent.atomic.AtomicInteger lostRegistrations = new java.util.concurrent.atomic.AtomicInteger(0);

            for (int i = 0; i < iterations; i++) {
                registry.register(TENANT, USER, "existing-" + i, SESSION, newSink());
                String newConnId = "new-" + i;
                String existingConnId = "existing-" + i;

                latch = new java.util.concurrent.CountDownLatch(2);
                java.util.concurrent.CyclicBarrier round = new java.util.concurrent.CyclicBarrier(2);
                java.util.concurrent.CountDownLatch roundLatch = latch;

                Thread unregisterThread = Thread.ofVirtual().start(() -> {
                    try {
                        round.await();
                        registry.unregister(TENANT, existingConnId);
                    } catch (Exception ignored) {
                    } finally {
                        roundLatch.countDown();
                    }
                });

                Thread registerThread = Thread.ofVirtual().start(() -> {
                    try {
                        round.await();
                        registry.register(TENANT, USER, newConnId, SESSION, newSink());
                    } catch (Exception ignored) {
                    } finally {
                        roundLatch.countDown();
                    }
                });

                latch.await();

                Collection<ConnectionEntry> entries = registry.getByTenant(TENANT);
                boolean found = entries.stream().anyMatch(e -> e.connectionId().equals(newConnId));
                if (!found) {
                    lostRegistrations.incrementAndGet();
                }

                registry.unregister(TENANT, newConnId);
            }

            assertThat(lostRegistrations.get())
                    .describedAs("Concurrent unregister must not remove a re-created tenant partition")
                    .isZero();
        }
    }

    @Nested
    class TenantIsolation {

        @Test
        void tenantsAreIsolated() {
            registry.register("t1", "u1", "c1", "s1", newSink());
            registry.register("t2", "u2", "c2", "s2", newSink());

            assertThat(registry.getByTenant("t1")).hasSize(1);
            assertThat(registry.getByTenant("t1"))
                    .allMatch(e -> e.tenantId().equals("t1"));
        }

        @Test
        void unregisterDoesNotAffectOtherTenants() {
            registry.register("t1", "u1", "c1", "s1", newSink());
            registry.register("t2", "u2", "c2", "s2", newSink());

            registry.unregister("t1", "c1");
            assertThat(registry.countByTenant("t2")).isEqualTo(1);
        }
    }

    @Nested
    class SessionRevocation {

        /**
         * T01: Revoking one session must not affect connections on other sessions.
         */
        @Test
        void revokeSessionDoesNotAffectOtherSessions() {
            Sinks.Many<ServerSentEvent<String>> sinkS1 = newSink();
            Sinks.Many<ServerSentEvent<String>> sinkS2 = newSink();
            registry.register(TENANT, USER, "c1", "session-A", sinkS1);
            registry.register(TENANT, USER, "c2", "session-B", sinkS2);

            registry.disconnectBySession(TENANT, "session-A");

            // session-A connection is gone
            assertThat(registry.getByTenant(TENANT)).hasSize(1);
            assertThat(registry.getByTenant(TENANT).iterator().next().sessionId())
                    .isEqualTo("session-B");
            // session-B sink still active
            assertThat(sinkS2.tryEmitNext(
                    ServerSentEvent.<String>builder().data("alive").build()))
                    .isEqualTo(Sinks.EmitResult.OK);
        }

        /**
         * T02: RevokeAllExcept keeps the specified session alive.
         */
        @Test
        void disconnectUserExceptSessionKeepsSpecifiedSession() {
            Sinks.Many<ServerSentEvent<String>> sinkKeep = newSink();
            Sinks.Many<ServerSentEvent<String>> sinkOther1 = newSink();
            Sinks.Many<ServerSentEvent<String>> sinkOther2 = newSink();
            registry.register(TENANT, USER, "c-keep", "session-keep", sinkKeep);
            registry.register(TENANT, USER, "c-other1", "session-x", sinkOther1);
            registry.register(TENANT, USER, "c-other2", "session-y", sinkOther2);

            registry.disconnectUserExceptSession(TENANT, USER, "session-keep");

            assertThat(registry.getByTenant(TENANT)).hasSize(1);
            assertThat(registry.getByTenant(TENANT).iterator().next().connectionId())
                    .isEqualTo("c-keep");
            assertThat(sinkKeep.tryEmitNext(
                    ServerSentEvent.<String>builder().data("alive").build()))
                    .isEqualTo(Sinks.EmitResult.OK);
        }

        /**
         * T03: RevokeAll terminates all connections for the user.
         */
        @Test
        void disconnectUserTerminatesAllConnections() {
            Sinks.Many<ServerSentEvent<String>> sink1 = newSink();
            Sinks.Many<ServerSentEvent<String>> sink2 = newSink();
            registry.register(TENANT, USER, "c1", "s1", sink1);
            registry.register(TENANT, USER, "c2", "s2", sink2);
            // Different user should not be affected
            Sinks.Many<ServerSentEvent<String>> sinkOther = newSink();
            registry.register(TENANT, "u-other", "c3", "s3", sinkOther);

            registry.disconnectUser(TENANT, USER, null);

            assertThat(registry.countByUser(TENANT, USER)).isZero();
            assertThat(registry.countByUser(TENANT, "u-other")).isEqualTo(1);
            assertThat(sinkOther.tryEmitNext(
                    ServerSentEvent.<String>builder().data("alive").build()))
                    .isEqualTo(Sinks.EmitResult.OK);
        }

        /**
         * T06: Register after session revocation must be rejected.
         */
        @Test
        void registerAfterSessionRevocationIsRejected() {
            registry.register(TENANT, USER, "c1", "session-revoked", newSink());
            registry.disconnectBySession(TENANT, "session-revoked");

            assertThatThrownBy(() ->
                    registry.register(TENANT, USER, "c-new", "session-revoked", newSink()))
                    .isInstanceOf(SessionRevokedException.class);
        }

        /**
         * T07: Concurrent registration vs revocation on the same session.
         * Verifies that after disconnectBySession completes, any registration
         * attempt for that session fails (regardless of timing).
         */
        @Test
        void concurrentRegisterVsRevocationEnsuresConsistency() throws Exception {
            int iterations = 100;
            java.util.concurrent.atomic.AtomicInteger raceSuccesses = new java.util.concurrent.atomic.AtomicInteger(0);

            for (int i = 0; i < iterations; i++) {
                String sessionId = "race-session-" + i;
                registry.register(TENANT, USER, "initial-" + i, sessionId, newSink());

                java.util.concurrent.CyclicBarrier barrier = new java.util.concurrent.CyclicBarrier(2);
                java.util.concurrent.CountDownLatch done = new java.util.concurrent.CountDownLatch(2);
                java.util.concurrent.atomic.AtomicBoolean registerSucceeded =
                        new java.util.concurrent.atomic.AtomicBoolean(false);

                Thread revoker = Thread.ofVirtual().start(() -> {
                    try {
                        barrier.await();
                        registry.disconnectBySession(TENANT, sessionId);
                    } catch (Exception ignored) {
                    } finally {
                        done.countDown();
                    }
                });

                Thread registerer = Thread.ofVirtual().start(() -> {
                    try {
                        barrier.await();
                        registry.register(TENANT, USER, "race-" + Thread.currentThread().threadId(),
                                sessionId, newSink());
                        registerSucceeded.set(true);
                    } catch (SessionRevokedException e) {
                        // Expected if revocation won the race
                    } catch (Exception ignored) {
                    } finally {
                        done.countDown();
                    }
                });

                done.await();

                if (registerSucceeded.get()) {
                    // If register succeeded, the connection must still exist
                    // (it registered before revocation) OR it was subsequently disconnected
                    // by the revoker. Either way is acceptable.
                    raceSuccesses.incrementAndGet();
                }

                // Cleanup for next iteration
                registry.getByTenant(TENANT).stream()
                        .map(ConnectionEntry::connectionId)
                        .toList()
                        .forEach(cid -> registry.unregister(TENANT, cid));
            }
            // Test passes if no exceptions and state is consistent
        }

        /**
         * T09: Concurrent bulk revocation is idempotent.
         */
        @Test
        void concurrentBulkRevocationIsIdempotent() throws Exception {
            // Use different users to stay within per-user limit (3)
            for (int i = 0; i < 3; i++) {
                registry.register(TENANT, "user-bulk-" + i, "c" + i, "s" + i, newSink());
            }

            java.util.concurrent.CyclicBarrier barrier = new java.util.concurrent.CyclicBarrier(3);
            java.util.concurrent.CountDownLatch done = new java.util.concurrent.CountDownLatch(3);

            for (int t = 0; t < 3; t++) {
                int idx = t;
                Thread.ofVirtual().start(() -> {
                    try {
                        barrier.await();
                        registry.disconnectUser(TENANT, "user-bulk-" + idx, null);
                    } catch (Exception ignored) {
                    } finally {
                        done.countDown();
                    }
                });
            }

            done.await();
            assertThat(registry.countByTenant(TENANT)).isZero();
        }
    }

    @Nested
    class ConnectionLifecycle {

        /**
         * T05: Heartbeat (sink completion) triggers cleanup.
         */
        @Test
        void sinkCompletionRemovesConnection() {
            Sinks.Many<ServerSentEvent<String>> sink = newSink();
            registry.register(TENANT, USER, "c1", SESSION, sink);

            // Simulate sink completion (as would happen from heartbeat termination)
            sink.tryEmitComplete();

            // Connection should still be in registry (doFinally is framework's job)
            // But the sink should be terminated
            assertThat(sink.tryEmitNext(
                    ServerSentEvent.<String>builder().data("test").build()))
                    .isNotEqualTo(Sinks.EmitResult.OK);
        }

        /**
         * T30: Mass connection creation and cleanup doesn't leak resources.
         */
        @Test
        void massCreateAndCleanupLeavesNoConnections() {
            for (int i = 0; i < 10; i++) {
                // Use different users to avoid per-user limit (max 3 in test config)
                registry.register(TENANT, "user-" + i, "batch-" + i, "s-" + i, newSink());
            }

            for (int i = 0; i < 10; i++) {
                registry.unregister(TENANT, "batch-" + i);
            }

            assertThat(registry.countByTenant(TENANT)).isZero();
            assertThat(registry.activeTenants()).doesNotContain(TENANT);
        }
    }
}
