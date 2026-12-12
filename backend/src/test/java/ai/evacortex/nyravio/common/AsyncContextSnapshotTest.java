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
package ai.evacortex.nyravio.common;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ai.evacortex.nyravio.tenant.TenantContext;
import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.context.SecurityContextImpl;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

/**
 * Verifies context propagation and cleanup across async boundaries.
 */
class AsyncContextSnapshotTest {

    @AfterEach
    void cleanup() {
        try { TenantContext.clear(); } catch (Exception ignored) {}
        MDC.clear();
        SecurityContextHolder.clearContext();
    }

    @Test
    void propagatesTenantToVirtualThread() throws Exception {
        TenantContext.set("acme");
        AsyncContextSnapshot snapshot = AsyncContextSnapshot.capture();

        AtomicReference<String> observed = new AtomicReference<>();
        CountDownLatch done = new CountDownLatch(1);

        Thread.ofVirtual().start(snapshot.wrap(() -> {
            observed.set(TenantContext.get());
            done.countDown();
        }));

        assertThat(done.await(5, TimeUnit.SECONDS)).isTrue();
        assertThat(observed.get()).isEqualTo("acme");
    }

    @Test
    void propagatesMdcToVirtualThread() throws Exception {
        MDC.put("correlationId", "req-123");
        MDC.put("tenantId", "acme");
        AsyncContextSnapshot snapshot = AsyncContextSnapshot.capture();

        AtomicReference<String> observedCorrelation = new AtomicReference<>();
        AtomicReference<String> observedTenant = new AtomicReference<>();
        CountDownLatch done = new CountDownLatch(1);

        Thread.ofVirtual().start(snapshot.wrap(() -> {
            observedCorrelation.set(MDC.get("correlationId"));
            observedTenant.set(MDC.get("tenantId"));
            done.countDown();
        }));

        assertThat(done.await(5, TimeUnit.SECONDS)).isTrue();
        assertThat(observedCorrelation.get()).isEqualTo("req-123");
        assertThat(observedTenant.get()).isEqualTo("acme");
    }

    @Test
    void propagatesSecurityContextToVirtualThread() throws Exception {
        var auth = new TestingAuthenticationToken("user1", "pass", "ROLE_USER");
        SecurityContextHolder.setContext(new SecurityContextImpl(auth));
        AsyncContextSnapshot snapshot = AsyncContextSnapshot.capture();

        AtomicReference<String> observedPrincipal = new AtomicReference<>();
        CountDownLatch done = new CountDownLatch(1);

        Thread.ofVirtual().start(snapshot.wrap(() -> {
            var ctx = SecurityContextHolder.getContext();
            if (ctx.getAuthentication() != null) {
                observedPrincipal.set(ctx.getAuthentication().getName());
            }
            done.countDown();
        }));

        assertThat(done.await(5, TimeUnit.SECONDS)).isTrue();
        assertThat(observedPrincipal.get()).isEqualTo("user1");
    }

    @Test
    void cleansUpAfterTaskCompletion() throws Exception {
        TenantContext.set("acme");
        MDC.put("correlationId", "req-123");
        AsyncContextSnapshot snapshot = AsyncContextSnapshot.capture();

        AtomicReference<String> tenantAfter = new AtomicReference<>();
        AtomicReference<String> mdcAfter = new AtomicReference<>();
        CountDownLatch done = new CountDownLatch(1);

        Thread.ofVirtual().start(() -> {
            // Run the wrapped task, then check cleanup
            snapshot.wrap(() -> {
                // Task body — context is installed here
            }).run();
            // After wrapped task: context should be cleaned up
            tenantAfter.set(TenantContext.get());
            mdcAfter.set(MDC.get("correlationId"));
            done.countDown();
        });

        assertThat(done.await(5, TimeUnit.SECONDS)).isTrue();
        assertThat(tenantAfter.get()).isNull();
        assertThat(mdcAfter.get()).isNull();
    }

    @Test
    void cleansUpAfterTaskException() throws Exception {
        TenantContext.set("acme");
        AsyncContextSnapshot snapshot = AsyncContextSnapshot.capture();

        AtomicReference<String> tenantAfter = new AtomicReference<>();
        CountDownLatch done = new CountDownLatch(1);

        Thread.ofVirtual().start(() -> {
            try {
                snapshot.wrap((Runnable) () -> {
                    throw new RuntimeException("test failure");
                }).run();
            } catch (RuntimeException ignored) {}
            tenantAfter.set(TenantContext.get());
            done.countDown();
        });

        assertThat(done.await(5, TimeUnit.SECONDS)).isTrue();
        assertThat(tenantAfter.get()).isNull();
    }

    @Test
    void captureRequiringTenantFailsWhenNoTenant() {
        assertThatThrownBy(AsyncContextSnapshot::captureRequiringTenant)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Tenant context required");
    }

    @Test
    void captureRequiringTenantSucceedsWithTenant() {
        TenantContext.set("acme");
        AsyncContextSnapshot snapshot = AsyncContextSnapshot.captureRequiringTenant();
        assertThat(snapshot.tenantId()).isEqualTo("acme");
    }

    @Test
    void concurrentTasksDoNotCrossContaminate() throws Exception {
        var executor = Executors.newVirtualThreadPerTaskExecutor();
        int taskCount = 50;
        CountDownLatch allDone = new CountDownLatch(taskCount);
        AtomicReference<AssertionError> failure = new AtomicReference<>();

        for (int i = 0; i < taskCount; i++) {
            String tenantId = "tenant-" + i;
            String correlationId = "req-" + i;

            TenantContext.set(tenantId);
            MDC.put("correlationId", correlationId);
            AsyncContextSnapshot snapshot = AsyncContextSnapshot.capture();
            TenantContext.clear();
            MDC.clear();

            executor.execute(snapshot.wrap(() -> {
                try {
                    assertThat(TenantContext.get()).isEqualTo(tenantId);
                    assertThat(MDC.get("correlationId")).isEqualTo(correlationId);
                    // Brief pause to increase interleaving probability
                    Thread.sleep(1);
                    assertThat(TenantContext.get()).isEqualTo(tenantId);
                    assertThat(MDC.get("correlationId")).isEqualTo(correlationId);
                } catch (AssertionError e) {
                    failure.compareAndSet(null, e);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                } finally {
                    allDone.countDown();
                }
            }));
        }

        assertThat(allDone.await(10, TimeUnit.SECONDS)).isTrue();
        executor.shutdown();
        if (failure.get() != null) {
            throw failure.get();
        }
    }

    @Test
    void callableWrapPropagatesAndCleans() throws Exception {
        TenantContext.set("acme");
        MDC.put("correlationId", "req-42");
        AsyncContextSnapshot snapshot = AsyncContextSnapshot.capture();

        AtomicReference<String> resultRef = new AtomicReference<>();
        AtomicReference<String> tenantAfter = new AtomicReference<>();
        CountDownLatch done = new CountDownLatch(1);

        Thread.ofVirtual().start(() -> {
            try {
                String result = snapshot.wrap(() -> {
                    assertThat(TenantContext.get()).isEqualTo("acme");
                    assertThat(MDC.get("correlationId")).isEqualTo("req-42");
                    return "ok";
                }).call();
                resultRef.set(result);
            } catch (Exception e) {
                resultRef.set("error: " + e.getMessage());
            }
            tenantAfter.set(TenantContext.get());
            done.countDown();
        });

        assertThat(done.await(5, TimeUnit.SECONDS)).isTrue();
        assertThat(resultRef.get()).isEqualTo("ok");
        assertThat(tenantAfter.get()).isNull();
    }

    @Test
    void nestedExecutionRestoresOuterContext() throws Exception {
        TenantContext.set("outer-tenant");
        MDC.put("correlationId", "outer-req");
        AsyncContextSnapshot outerSnapshot = AsyncContextSnapshot.capture();

        TenantContext.clear();
        TenantContext.set("inner-tenant");
        MDC.put("correlationId", "inner-req");
        AsyncContextSnapshot innerSnapshot = AsyncContextSnapshot.capture();
        TenantContext.clear();
        MDC.clear();

        AtomicReference<String> tenantDuringInner = new AtomicReference<>();
        AtomicReference<String> tenantAfterInner = new AtomicReference<>();
        AtomicReference<String> mdcAfterInner = new AtomicReference<>();
        CountDownLatch done = new CountDownLatch(1);

        Thread.ofVirtual().start(outerSnapshot.wrap(() -> {
            // Outer context is installed
            assertThat(TenantContext.get()).isEqualTo("outer-tenant");
            assertThat(MDC.get("correlationId")).isEqualTo("outer-req");

            // Nest the inner snapshot
            innerSnapshot.wrap((Runnable) () -> {
                tenantDuringInner.set(TenantContext.get());
            }).run();

            // After inner task, outer context must be restored
            tenantAfterInner.set(TenantContext.get());
            mdcAfterInner.set(MDC.get("correlationId"));
            done.countDown();
        }));

        assertThat(done.await(5, TimeUnit.SECONDS)).isTrue();
        assertThat(tenantDuringInner.get()).isEqualTo("inner-tenant");
        assertThat(tenantAfterInner.get()).isEqualTo("outer-tenant");
        assertThat(mdcAfterInner.get()).isEqualTo("outer-req");
    }

    @Test
    void securityContextDefensiveCopyPreventsCrossThreadMutation() throws Exception {
        var auth = new TestingAuthenticationToken("original-user", "pass", "ROLE_USER");
        SecurityContextImpl originalCtx = new SecurityContextImpl(auth);
        SecurityContextHolder.setContext(originalCtx);
        AsyncContextSnapshot snapshot = AsyncContextSnapshot.capture();

        // Mutate the original context after capture
        var newAuth = new TestingAuthenticationToken("mutated-user", "pass", "ROLE_ADMIN");
        originalCtx.setAuthentication(newAuth);

        AtomicReference<String> observedPrincipal = new AtomicReference<>();
        CountDownLatch done = new CountDownLatch(1);

        Thread.ofVirtual().start(snapshot.wrap(() -> {
            var ctx = SecurityContextHolder.getContext();
            if (ctx.getAuthentication() != null) {
                observedPrincipal.set(ctx.getAuthentication().getName());
            }
            done.countDown();
        }));

        assertThat(done.await(5, TimeUnit.SECONDS)).isTrue();
        // The snapshot captured a defensive copy — the mutation should not propagate
        assertThat(observedPrincipal.get()).isEqualTo("original-user");
    }

    @Test
    void concurrentWrapsOfSameSnapshotGetIsolatedSecurityContexts() throws Exception {
        var auth = new TestingAuthenticationToken("shared-user", "pass", "ROLE_USER");
        SecurityContextHolder.setContext(new SecurityContextImpl(auth));
        AsyncContextSnapshot snapshot = AsyncContextSnapshot.capture();
        SecurityContextHolder.clearContext();

        CountDownLatch bothInstalled = new CountDownLatch(2);
        CountDownLatch proceed = new CountDownLatch(1);
        AtomicReference<SecurityContext> ctxA = new AtomicReference<>();
        AtomicReference<SecurityContext> ctxB = new AtomicReference<>();

        Runnable taskA = snapshot.wrap(() -> {
            ctxA.set(SecurityContextHolder.getContext());
            bothInstalled.countDown();
            try { proceed.await(5, TimeUnit.SECONDS); } catch (InterruptedException ignored) {}
        });
        Runnable taskB = snapshot.wrap(() -> {
            ctxB.set(SecurityContextHolder.getContext());
            bothInstalled.countDown();
            try { proceed.await(5, TimeUnit.SECONDS); } catch (InterruptedException ignored) {}
        });

        Thread.ofVirtual().start(taskA);
        Thread.ofVirtual().start(taskB);
        assertThat(bothInstalled.await(5, TimeUnit.SECONDS)).isTrue();

        // Both should have the same Authentication but different SecurityContext instances
        assertThat(ctxA.get().getAuthentication().getName()).isEqualTo("shared-user");
        assertThat(ctxB.get().getAuthentication().getName()).isEqualTo("shared-user");
        assertThat(ctxA.get()).isNotSameAs(ctxB.get());

        proceed.countDown();
    }

    @Test
    void captureWithoutTenantDoesNotSetTenantOnTarget() throws Exception {
        // No tenant set on capturing thread
        MDC.put("correlationId", "req-99");
        AsyncContextSnapshot snapshot = AsyncContextSnapshot.capture();

        AtomicReference<String> observedTenant = new AtomicReference<>();
        AtomicReference<String> observedCorrelation = new AtomicReference<>();
        CountDownLatch done = new CountDownLatch(1);

        Thread.ofVirtual().start(snapshot.wrap(() -> {
            observedTenant.set(TenantContext.get());
            observedCorrelation.set(MDC.get("correlationId"));
            done.countDown();
        }));

        assertThat(done.await(5, TimeUnit.SECONDS)).isTrue();
        assertThat(observedTenant.get()).isNull();
        assertThat(observedCorrelation.get()).isEqualTo("req-99");
    }

    @Test
    void emptySnapshotClearsPreExistingTenantAndRestores() throws Exception {
        // Snapshot captured without tenant
        AsyncContextSnapshot emptySnapshot = AsyncContextSnapshot.capture();

        AtomicReference<String> tenantDuringTask = new AtomicReference<>();
        AtomicReference<String> tenantAfterTask = new AtomicReference<>();
        CountDownLatch done = new CountDownLatch(1);

        Thread.ofVirtual().start(() -> {
            // Target thread already has a tenant from prior work
            TenantContext.set("pre-existing");

            emptySnapshot.wrap((Runnable) () -> {
                // Empty snapshot should have cleared the tenant
                tenantDuringTask.set(TenantContext.get());
            }).run();

            // After wrapped task, pre-existing tenant must be restored
            tenantAfterTask.set(TenantContext.get());
            done.countDown();
        });

        assertThat(done.await(5, TimeUnit.SECONDS)).isTrue();
        assertThat(tenantDuringTask.get()).isNull();
        assertThat(tenantAfterTask.get()).isEqualTo("pre-existing");
    }

    @Test
    void reactorPersistencePreservesContextAfterThreadSwitch() {
        TenantContext.set("reactor-tenant");
        MDC.put("correlationId", "reactor-req");
        AsyncContextSnapshot snapshot = AsyncContextSnapshot.capture();

        AtomicReference<String> observedTenant = new AtomicReference<>();
        AtomicReference<String> observedCorrelation = new AtomicReference<>();
        AtomicReference<String> executingThread = new AtomicReference<>();

        // Simulate the persistence pattern: Mono.fromRunnable(snapshot.wrap(...))
        // subscribed on a different scheduler, verifying context survives the hop.
        Mono.fromRunnable(snapshot.wrap(() -> {
            observedTenant.set(TenantContext.get());
            observedCorrelation.set(MDC.get("correlationId"));
            executingThread.set(Thread.currentThread().getName());
        }))
        .subscribeOn(Schedulers.boundedElastic())
        .block(Duration.ofSeconds(5));

        assertThat(observedTenant.get()).isEqualTo("reactor-tenant");
        assertThat(observedCorrelation.get()).isEqualTo("reactor-req");
        // Verify it actually ran on a different thread
        assertThat(executingThread.get()).isNotEqualTo(Thread.currentThread().getName());
    }
}
