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
package ai.evacortex.nyravio.llm;

import java.io.InputStream;
import reactor.core.publisher.Flux;

public class StubLlmAdapter implements LlmAdapter {

    @Override
    public ProviderType providerType() {
        return ProviderType.LOCAL;
    }

    @Override
    public String translateRequest(ChatCompletionRequest request,
                                   ProviderRoute route) {
        return "{\"prompt\":\"stub\"}";
    }

    @Override
    public String resolveEndpoint(ProviderRoute route,
                                  ChatCompletionRequest request) {
        return "/v1/chat/completions";
    }

    @Override
    public Flux<StreamEvent> translateStream(ProviderRoute route,
                                             InputStream responseStream) {
        return Flux.just(
                new StreamEvent.ContentDelta("Hello from stub"),
                new StreamEvent.UsageReport(10, 5, null, null, null),
                new StreamEvent.FinishEvent(FinishReason.STOP, null));
    }
}
