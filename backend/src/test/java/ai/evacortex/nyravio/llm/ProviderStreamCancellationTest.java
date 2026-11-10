/*
 * Nyravio — Open-Source AI Workspace
 *
 * Copyright (c) 2026 Aleksandr Listopad.
 * Developed by EvaCortex Lab.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at:
 *
 *     https://www.apache.org/licenses/LICENSE-2.0
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package ai.evacortex.nyravio.llm;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.InputStream;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import reactor.core.Disposable;
import reactor.core.scheduler.Schedulers;
import tools.jackson.databind.ObjectMapper;

/** Closing an SSE stream on cancel is required even if the socket read blocks. */
class ProviderStreamCancellationTest {

    @Test
    void cancellingEachProviderStreamClosesBlockedSocket() throws Exception {
        ObjectMapper mapper = new ObjectMapper();
        for (LlmAdapter adapter : List.<LlmAdapter>of(
                new OpenAiAdapter(mapper),
                new LocalAdapter(mapper),
                new GoogleAdapter(mapper),
                new AnthropicAdapter(mapper))) {
            BlockingInput stream = new BlockingInput();
            Disposable subscription = adapter.translateStream(null, stream)
                    .subscribeOn(Schedulers.boundedElastic())
                    .subscribe();
            try {
                assertThat(stream.started.await(3, TimeUnit.SECONDS))
                        .as(adapter.getClass().getSimpleName() + " started reading")
                        .isTrue();
                subscription.dispose();
                assertThat(stream.closed.await(3, TimeUnit.SECONDS))
                        .as(adapter.getClass().getSimpleName() + " closes on cancellation")
                        .isTrue();
            } finally {
                stream.close(); // Never strand a scheduler thread after assertion failure.
                subscription.dispose();
            }
        }
    }

    /** Ignores thread interruption: only an actual close() can release read(). */
    private static final class BlockingInput extends InputStream {
        final CountDownLatch started = new CountDownLatch(1);
        final CountDownLatch closed = new CountDownLatch(1);

        @Override
        public int read() throws IOException {
            started.countDown();
            while (closed.getCount() != 0) {
                try {
                    closed.await(100, TimeUnit.MILLISECONDS);
                } catch (InterruptedException ignored) {
                    // Disposing a scheduler may interrupt the thread without
                    // closing the socket. Require close() to make progress.
                }
            }
            throw new IOException("cancelled stream");
        }

        @Override
        public void close() {
            closed.countDown();
        }
    }
}
