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

import ai.evacortex.nyravio.tenant.TenantContext;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.security.core.context.SecurityContextHolder;

class ContextPropagatingTaskDecoratorTest {

    @AfterEach
    void cleanup() {
        try { TenantContext.clear(); } catch (Exception ignored) {}
        MDC.clear();
        SecurityContextHolder.clearContext();
    }

    @Test
    void decoratedTaskReceivesCapturedContext() throws Exception {
        TenantContext.set("acme");
        MDC.put("correlationId", "req-1");
        var decorator = new ContextPropagatingTaskDecorator(false);

        AtomicReference<String> observedTenant = new AtomicReference<>();
        AtomicReference<String> observedCorrelation = new AtomicReference<>();
        CountDownLatch done = new CountDownLatch(1);

        Runnable decorated = decorator.decorate(() -> {
            observedTenant.set(TenantContext.get());
            observedCorrelation.set(MDC.get("correlationId"));
            done.countDown();
        });

        Thread.ofVirtual().start(decorated);
        assertThat(done.await(5, TimeUnit.SECONDS)).isTrue();
        assertThat(observedTenant.get()).isEqualTo("acme");
        assertThat(observedCorrelation.get()).isEqualTo("req-1");
    }

    @Test
    void decoratedTaskCleansUpAfterCompletion() throws Exception {
        TenantContext.set("acme");
        var decorator = new ContextPropagatingTaskDecorator(false);

        AtomicReference<String> tenantAfter = new AtomicReference<>();
        CountDownLatch done = new CountDownLatch(1);

        Runnable decorated = decorator.decorate(() -> {
            // task body
        });

        Thread.ofVirtual().start(() -> {
            decorated.run();
            tenantAfter.set(TenantContext.get());
            done.countDown();
        });

        assertThat(done.await(5, TimeUnit.SECONDS)).isTrue();
        assertThat(tenantAfter.get()).isNull();
    }

    @Test
    void tenantRequiredModeRejectsWithoutTenant() {
        var decorator = new ContextPropagatingTaskDecorator(true);
        assertThatThrownBy(() -> decorator.decorate(() -> {}))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Tenant context required");
    }

    @Test
    void tenantRequiredModeAcceptsWithTenant() {
        TenantContext.set("acme");
        var decorator = new ContextPropagatingTaskDecorator(true);
        // Should not throw
        Runnable decorated = decorator.decorate(() -> {});
        assertThat(decorated).isNotNull();
    }

    @Test
    void exceptionInTaskStillTriggersCleanup() throws Exception {
        TenantContext.set("acme");
        var decorator = new ContextPropagatingTaskDecorator(false);

        AtomicReference<String> tenantAfter = new AtomicReference<>();
        CountDownLatch done = new CountDownLatch(1);

        Runnable decorated = decorator.decorate(() -> {
            throw new RuntimeException("intentional");
        });

        Thread.ofVirtual().start(() -> {
            try {
                decorated.run();
            } catch (RuntimeException ignored) {}
            tenantAfter.set(TenantContext.get());
            done.countDown();
        });

        assertThat(done.await(5, TimeUnit.SECONDS)).isTrue();
        assertThat(tenantAfter.get()).isNull();
    }

    @Test
    void optionalModeWorksWithoutTenant() throws Exception {
        MDC.put("correlationId", "req-2");
        var decorator = new ContextPropagatingTaskDecorator(false);

        AtomicReference<String> observedCorrelation = new AtomicReference<>();
        CountDownLatch done = new CountDownLatch(1);

        Runnable decorated = decorator.decorate(() -> {
            observedCorrelation.set(MDC.get("correlationId"));
            done.countDown();
        });

        Thread.ofVirtual().start(decorated);
        assertThat(done.await(5, TimeUnit.SECONDS)).isTrue();
        assertThat(observedCorrelation.get()).isEqualTo("req-2");
    }
}
