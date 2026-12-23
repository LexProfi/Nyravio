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
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

class PlatformSerializationTest {
    @Test
    void preservesInstructionOrderAndTransportsToolResultsOnlyInTheToolRound() {
        var mapper = new ObjectMapper();
        var messages = List.of(
                new MessageEntry(LlmRole.SYSTEM, "platform", null, null),
                new MessageEntry(LlmRole.DEVELOPER, "custom", null, null),
                new MessageEntry(LlmRole.USER, "question", null, null),
                new MessageEntry(LlmRole.ASSISTANT, null, null, """
                    [{"id":"test1","type":"function","function":{"name":"lookup","arguments":"{\\"q\\":\\"topic\\"}"}}]
                    """),
                new MessageEntry(LlmRole.TOOL, "data", "test1", null));
        var tools = List.of(new ToolDefinition("lookup", "Fetch data", """
                {"type":"object","properties":{"q":{"type":"string"}},"required":["q"]}
                """));
        for (LlmAdapter a : List.of(new GoogleAdapter(mapper), new AnthropicAdapter(mapper),
                new LocalAdapter(mapper), new OpenAiAdapter(mapper))) {
            for (boolean fc : List.of(true, false)) {
                var r = new ChatCompletionRequest("example", fc ? messages : messages.subList(0, 3),
                        true, null, 768, fc ? tools : null, null, null, null, null, null);
                String wire = a.translateRequest(r, null).toString();
                assertThat(wire).as(a.getClass().getSimpleName())
                        .containsSubsequence("platform", "custom", "question")
                        .containsOnlyOnce("platform").containsOnlyOnce("custom").containsOnlyOnce("question");
                assertThat(mapper.readTree(wire).has("tools")).isEqualTo(fc);
                assertThat(wire.contains("\"data\"")).isEqualTo(fc);
                assertThat(wire.contains("\"lookup\"")).isEqualTo(fc);
            }
        }
    }
}
