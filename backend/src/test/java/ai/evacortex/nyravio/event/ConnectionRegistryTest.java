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

    private ConnectionRegistry registry;

    private Sinks.Many<ServerSentEvent<String>> newSink() {
        return Sinks.many().unicast().onBackpressureBuffer();
    }

    @BeforeEach
    void setUp() {
        RealtimeEventProperties props = new RealtimeEventProperties(
                true, 30, 1000, 60, 100, 3, 10, 500);
        registry = new ConnectionRegistry(props);
    }

    @Nested
    class Register {

        @Test
        void registersConnection() {
            ConnectionEntry entry = registry.register(TENANT, USER, "c1", newSink());
            assertThat(entry.connectionId()).isEqualTo("c1");
            assertThat(entry.tenantId()).isEqualTo(TENANT);
            assertThat(entry.userId()).isEqualTo(USER);
            assertThat(entry.connectedAt()).isNotNull();
        }

        @Test
        void multipleConnectionsForSameUser() {
            registry.register(TENANT, USER, "c1", newSink());
            registry.register(TENANT, USER, "c2", newSink());
            assertThat(registry.countByUser(TENANT, USER)).isEqualTo(2);
        }

        @Test
        void connectionFromDifferentUsers() {
            registry.register(TENANT, "u1", "c1", newSink());
            registry.register(TENANT, "u2", "c2", newSink());
            assertThat(registry.countByTenant(TENANT)).isEqualTo(2);
        }
    }

    @Nested
    class Limits {

        @Test
        void throwsWhenPerUserLimitExceeded() {
            registry.register(TENANT, USER, "c1", newSink());
            registry.register(TENANT, USER, "c2", newSink());
            registry.register(TENANT, USER, "c3", newSink());

            assertThatThrownBy(() -> registry.register(TENANT, USER, "c4", newSink()))
                    .isInstanceOf(ConnectionLimitExceededException.class)
                    .hasMessageContaining("Per-user");
        }

        @Test
        void throwsWhenPerTenantLimitExceeded() {
            for (int i = 0; i < 10; i++) {
                registry.register(TENANT, "user-" + i, "c" + i, newSink());
            }

            assertThatThrownBy(() -> registry.register(TENANT, "user-10", "c10", newSink()))
                    .isInstanceOf(ConnectionLimitExceededException.class)
                    .hasMessageContaining("Tenant");
        }

        @Test
        void differentTenantsHaveIndependentUserLimits() {
            registry.register("t1", USER, "c1", newSink());
            registry.register("t1", USER, "c2", newSink());
            registry.register("t1", USER, "c3", newSink());

            registry.register("t2", USER, "c4", newSink());
            assertThat(registry.countByUser("t2", USER)).isEqualTo(1);
        }

        @Test
        void differentTenantsHaveIndependentTenantLimits() {
            for (int i = 0; i < 10; i++) {
                registry.register("t1", "user-" + i, "c1-" + i, newSink());
            }

            registry.register("t2", "user-0", "c2-0", newSink());
            assertThat(registry.countByTenant("t2")).isEqualTo(1);
        }
    }

    @Nested
    class Unregister {

        @Test
        void removesConnection() {
            registry.register(TENANT, USER, "c1", newSink());
            registry.unregister(TENANT, "c1");
            assertThat(registry.countByTenant(TENANT)).isZero();
        }

        @Test
        void completesSinkOnUnregister() {
            Sinks.Many<ServerSentEvent<String>> sink = newSink();
            registry.register(TENANT, USER, "c1", sink);
            registry.unregister(TENANT, "c1");

            Sinks.EmitResult result = sink.tryEmitNext(
                    ServerSentEvent.<String>builder().data("test").build());
            assertThat(result).isNotEqualTo(Sinks.EmitResult.OK);
        }

        @Test
        void noOpForUnknownConnection() {
            registry.register(TENANT, USER, "c1", newSink());
            registry.unregister(TENANT, "unknown");
            assertThat(registry.countByTenant(TENANT)).isEqualTo(1);
        }

        @Test
        void noOpForUnknownTenant() {
            registry.unregister("unknown-tenant", "c1");
        }

        @Test
        void removesEmptyTenantPartition() {
            registry.register(TENANT, USER, "c1", newSink());
            registry.unregister(TENANT, "c1");
            assertThat(registry.activeTenants()).doesNotContain(TENANT);
        }
    }

    @Nested
    class Lookup {

        @Test
        void getByTenantReturnsAllConnections() {
            registry.register(TENANT, "u1", "c1", newSink());
            registry.register(TENANT, "u2", "c2", newSink());

            Collection<ConnectionEntry> entries = registry.getByTenant(TENANT);
            assertThat(entries).hasSize(2);
        }

        @Test
        void getByTenantReturnsEmptyForUnknown() {
            assertThat(registry.getByTenant("unknown")).isEmpty();
        }

        @Test
        void getByUserReturnsMatchingConnections() {
            registry.register(TENANT, "u1", "c1", newSink());
            registry.register(TENANT, "u1", "c2", newSink());
            registry.register(TENANT, "u2", "c3", newSink());

            Collection<ConnectionEntry> entries = registry.getByUser(TENANT, "u1");
            assertThat(entries).hasSize(2);
            assertThat(entries).allMatch(e -> e.userId().equals("u1"));
        }

        @Test
        void getByUserReturnsEmptyForUnknownUser() {
            registry.register(TENANT, "u1", "c1", newSink());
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
            registry.register(TENANT, USER, "c1", newSink());
            registry.register(TENANT, USER, "c2", newSink());
            registry.register(TENANT, "u2", "c3", newSink());
            assertThat(registry.countByUser(TENANT, USER)).isEqualTo(2);
        }

        @Test
        void countByUserReturnsZeroForUnknown() {
            assertThat(registry.countByUser(TENANT, "unknown")).isZero();
        }

        @Test
        void countByTenantReturnsCorrectCount() {
            registry.register(TENANT, "u1", "c1", newSink());
            registry.register(TENANT, "u2", "c2", newSink());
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
            registry.register("t1", USER, "c1", newSink());
            registry.register("t2", USER, "c2", newSink());
            assertThat(registry.activeTenants()).containsExactlyInAnyOrder("t1", "t2");
        }

        @Test
        void emptyWhenNoConnections() {
            assertThat(registry.activeTenants()).isEmpty();
        }

        @Test
        void removedAfterAllDisconnected() {
            registry.register(TENANT, USER, "c1", newSink());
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
            registry.register("t1", "u1", "c1", sink1);
            registry.register("t2", "u2", "c2", sink2);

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

        /**
         * Regression: unregister() used to read the tenant map OUTSIDE the lock,
         * then remove() inside the lock. If a concurrent register() re-created the
         * tenant map between the read and the lock acquisition, unregister() would
         * conditionally remove the NEW map (since it held a stale reference).
         *
         * Fix: moved tenants.get() inside the lock and used conditional
         * tenants.remove(key, mapInstance) to prevent removing a re-created partition.
         */
        @Test
        void concurrentUnregisterAndRegisterDoNotLoseTenantPartition() throws Exception {
            int iterations = 200;
            java.util.concurrent.CountDownLatch latch = new java.util.concurrent.CountDownLatch(2);
            java.util.concurrent.CyclicBarrier barrier = new java.util.concurrent.CyclicBarrier(2);
            java.util.concurrent.atomic.AtomicInteger lostRegistrations = new java.util.concurrent.atomic.AtomicInteger(0);

            for (int i = 0; i < iterations; i++) {
                registry.register(TENANT, USER, "existing-" + i, newSink());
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
                        registry.register(TENANT, USER, newConnId, newSink());
                    } catch (Exception ignored) {
                    } finally {
                        roundLatch.countDown();
                    }
                });

                latch.await();

                // The newly registered connection must be present
                Collection<ConnectionEntry> entries = registry.getByTenant(TENANT);
                boolean found = entries.stream().anyMatch(e -> e.connectionId().equals(newConnId));
                if (!found) {
                    lostRegistrations.incrementAndGet();
                }

                // Clean up for next iteration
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
            registry.register("t1", "u1", "c1", newSink());
            registry.register("t2", "u2", "c2", newSink());

            assertThat(registry.getByTenant("t1")).hasSize(1);
            assertThat(registry.getByTenant("t1"))
                    .allMatch(e -> e.tenantId().equals("t1"));
        }

        @Test
        void unregisterDoesNotAffectOtherTenants() {
            registry.register("t1", "u1", "c1", newSink());
            registry.register("t2", "u2", "c2", newSink());

            registry.unregister("t1", "c1");
            assertThat(registry.countByTenant("t2")).isEqualTo(1);
        }
    }
}
