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

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import java.util.Map;
import org.junit.jupiter.api.Test;

class LifecycleEventListenerTest {

    private final AlertWebhookService alertWebhookService = mock(AlertWebhookService.class);
    private final LifecycleEventListener listener = new LifecycleEventListener(alertWebhookService);

    @Test
    void onApplicationReadyFiresProcessStarted() {
        listener.onApplicationReady();

        verify(alertWebhookService).fire(eq("process.started"), any());
    }

    @Test
    void onContextClosedFiresProcessStopping() {
        listener.onContextClosed();

        verify(alertWebhookService).fire(eq("process.stopping"), any());
    }

    @Test
    void onApplicationReadyToleratesWebhookFailure() {
        doThrow(new RuntimeException("webhook unreachable"))
                .when(alertWebhookService).fire(any(), any());

        org.assertj.core.api.Assertions.assertThatCode(() -> listener.onApplicationReady())
                .doesNotThrowAnyException();
    }

    @Test
    void onContextClosedToleratesWebhookFailure() {
        doThrow(new RuntimeException("webhook unreachable"))
                .when(alertWebhookService).fire(any(), any());

        org.assertj.core.api.Assertions.assertThatCode(() -> listener.onContextClosed())
                .doesNotThrowAnyException();
    }
}
