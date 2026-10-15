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
import java.util.Map;
import reactor.core.publisher.Flux;

public interface LlmAdapter {

    ProviderType providerType();

    String translateRequest(ChatCompletionRequest request, ProviderRoute route);

    String resolveEndpoint(ProviderRoute route, ChatCompletionRequest request);

    Flux<StreamEvent> translateStream(ProviderRoute route,
                                      InputStream responseStream);

    default Map<String, String> defaultHeaders() {
        return Map.of();
    }
}
