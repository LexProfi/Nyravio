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

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import tools.jackson.databind.ObjectMapper;

/** Assert the actual wire role, including adapters with a separate system field. */
public final class EvidenceSerialization {
    private EvidenceSerialization() {}

    public static void assertUserData(List<MessageEntry> messages, String marker) {
        var mapper = new ObjectMapper();
        var request = new ChatCompletionRequest("example", messages, true, null, 512, List.of(),
                null, null, null, null, null);
        for (var adapter : List.of(new OpenAiAdapter(mapper), new GoogleAdapter(mapper),
                new AnthropicAdapter(mapper), new LocalAdapter(mapper))) {
            var wire = mapper.readTree(adapter.translateRequest(request, null));
            assertThat(wire.toString()).containsOnlyOnce(marker);
            var conversation = wire.has("contents") ? wire.path("contents") : wire.path("messages");
            assertThat(conversation.toString()).contains(marker);
            for (var entry : conversation) {
                if (entry.toString().contains(marker)) assertThat(entry.path("role").asString()).isEqualTo("user");
            }
        }
    }
}
