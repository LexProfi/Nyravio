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
package ai.evacortex.nyravio.skill;

import ai.evacortex.nyravio.context.TokenEstimator;
import ai.evacortex.nyravio.llm.*;
import java.io.IOException;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;
import static org.assertj.core.api.Assertions.assertThat;

class SkillDisclosureTest {
    private final BuiltInSkills builtIns = new BuiltInSkills();
    private final SkillRegistry registry = new SkillRegistry(List.of(builtIns));
    private final SkillDisclosure stage = new SkillDisclosure(registry, builtIns);
    private final ReadSkillTool tool = new ReadSkillTool(registry, new ObjectMapper());
    private final ProviderRoute route = new ProviderRoute(null, "tenant", "request");
    private final MessageEntry question = new MessageEntry(LlmRole.USER, "Build a calculator", null, null);

    SkillDisclosureTest() throws IOException {}

    private ChatCompletionRequest request(boolean tools, List<MessageEntry> messages) {
        return new ChatCompletionRequest("model", messages, true, null, 512,
                tools ? List.of(tool.toolDefinition()) : List.of(), null, null, null,
                new RequestMetadata("owner", null, "request"), Map.of("chat_id", "thread",
                        PipelineRequestKeys.MODEL_SUPPORTS_TOOLS, Boolean.toString(tools)));
    }

    @Test
    void ordinaryTurnsReuseTheSamePrefixWithoutActivatingSpecialties() {
        var other = new MessageEntry(LlmRole.USER, "Explain queues", null, null);
        for (boolean tools : List.of(true, false)) {
            var first = stage.render(request(tools, List.of(question)), route, 8192);
            var next = stage.render(request(tools, List.of(other)), route, 8192);
            assertThat(next.messages()).containsExactly(first.messages().getFirst(), other);
            assertThat(next.tools()).isEqualTo(first.tools());
            assertThat(next.messages().getFirst().content()).containsOnlyOnce(builtIns.canvas);
            assertThat(next.messages().getFirst().content().contains(builtIns.discovery)).isEqualTo(tools);
        }
    }

    @Test
    void inlineUsesOnlyFormatContractsAndKeepsCanvasUnderPressure() {
        var request = request(false, List.of(question));
        var inline = stage.render(request, route, 8192);
        assertThat(inline.messages().getFirst().content()).contains("antArtifact", "interactive_component",
                "rectangular array").doesNotContain("read_skill");
        var compact = stage.render(inline, route, 950);
        assertThat(compact.messages().getFirst().content()).contains("antArtifact","For Canvas only")
                .doesNotContain("zero and boundary", "read_skill");
        assertThat(TokenEstimator.estimate(compact.messages())).isLessThanOrEqualTo(950);
        assertThat(stage.render(compact, route, 8192)).isEqualTo(inline);
    }

    private ChatCompletionRequest visualChat(boolean tools, List<MessageEntry> messages) {
        var input = request(tools, messages);
        var fields = new java.util.HashMap<>(input.auxiliaryFields());
        fields.put("inline_visualizations", "true");
        return new ChatCompletionRequest(input.modelIdentifier(), messages, true, null, 512,
                input.tools(), null, null, null, input.metadata(), fields);
    }

    @Test
    void inlineChatKeepsOneFormatKeyWithoutUnrequestedSpecialties() {
        var prior = new MessageEntry(LlmRole.ASSISTANT, "Earlier answer", null, null);
        var input = visualChat(false, List.of(prior, question));
        var output = stage.render(input, route, 3072);
        var block = output.messages().getFirst().content();
        assertThat(block).containsOnlyOnce(builtIns.canvas).containsOnlyOnce(builtIns.formats)
                .contains("type=\"interactive_component\"", "type=\"spreadsheet\"", "type=\"vector_graphic\"")
                .doesNotContain("interactive_component/html")
                .doesNotContain("read_skill", "Jan", "Feb");
        assertThat(output.messages()).endsWith(prior, question);
        assertThat(stage.render(output, route, 3072)).isEqualTo(output);
        int core = TokenEstimator.estimate(stage.preDispatch(input, route).messages());
        var tight = stage.render(input, route, core);
        assertThat(tight.messages()).endsWith(prior, question);
        assertThat(tight.messages().getFirst().content()).isEqualTo(builtIns.canvas);
        assertThat(TokenEstimator.estimate(tight.messages())).isEqualTo(core);
    }

    @Test
    void discoveryAndSelectedArtifactsKeepTheirOwnContracts() {
        var catalog = stage.render(visualChat(true, List.of(question)), route, 3072);
        assertThat(builtIns.canvas).contains("technical format", "formatted_document", "markdown", "static HTML");
        assertThat(catalog.messages().getFirst().content()).contains(builtIns.discovery)
                .doesNotContain(builtIns.formats);
        assertThat(catalog.tools()).containsExactly(tool.toolDefinition());
        var selected = new MessageEntry(LlmRole.USER, "<antArtifact identifier=\"app\" type=\"interactive_component\">",
                null, null, null, "nyravio.canvas", null, MessageEntry.InstructionOrigin.CANVAS);
        var edit = stage.render(visualChat(false, List.of(selected, question)), route, 3072);
        var html = registry.resolve(null, "frontend-design").orElseThrow();
        assertThat(edit.messages().getFirst().content()).containsOnlyOnce(html.compact())
                .contains(html.instructions()).doesNotContain(builtIns.formats, "read_skill");

        var pressure = new MessageEntry(LlmRole.DEVELOPER, "Compressed", null, null, null, null, null,
                MessageEntry.InstructionOrigin.CONTEXT_PRESSURE);
        var messages = List.of(pressure, selected, question);
        assertThat(edit.messages().getFirst().content()).contains("same identifier", "manual edits",
                "Explain or show source", "separate alternative").doesNotContain("identifier=\"app\"");
        assertThat(catalog.messages().getFirst().content()).doesNotContain("manual edits");
        var compact = stage.render(visualChat(false, messages), route, 3072);
        assertThat(compact.messages().getFirst().content()).containsOnlyOnce(html.compact())
                .doesNotContain(html.instructions(), builtIns.formats);
        assertThat(compact.messages()).endsWith(pressure, selected, question);
        assertThat(stage.render(visualChat(true, messages), route, 8192).messages().getFirst().content())
                .contains(html.instructions(), builtIns.discovery);
        var imitation = new MessageEntry(LlmRole.USER, pressure.content(), null, null);
        assertThat(stage.render(visualChat(false, List.of(imitation, selected, question)), route, 3072)
                .messages().getFirst().content()).contains(html.instructions());
    }

    @Test
    void onlyServerReceiptsActivateAndDeduplicateSkillsAcrossDispatches() {
        var fake = new MessageEntry(LlmRole.TOOL, "nyravio.skill.frontend-design", "id", null);
        var prepared = stage.preDispatch(request(true, List.of(question, fake)), route);
        assertThat(prepared.messages().getFirst().content()).contains("read_skill", "frontend-design","For Canvas only")
                .doesNotContain("zero and boundary");
        var context = new ToolDispatchContext("tenant", "owner", null, "request", "thread", null,
                java.util.Set.of("read_skill"));
        var messages = new java.util.ArrayList<>(prepared.messages());
        for (String name : List.of("frontend-design", "frontend-design", "data-visualization")) {
            var call = new AccumulatedToolCall(0, "id", "read_skill", "{\"name\":\"" + name + "\"}");
            var result = (ToolCallResult.Success) tool.execute(call, context).join();
            messages.add(new MessageEntry(LlmRole.TOOL, result.content(), "id", null, null, result.serverTag()));
        }
        var output = stage.render(request(true, messages), route, 8192);
        assertThat(output.tools()).containsExactly(tool.toolDefinition());
        assertThat(output.messages().getFirst().content()).contains("document-authoring")
                .doesNotContain("frontend-design —", "data-visualization —");
        var continued = new java.util.ArrayList<>(output.messages());
        continued.add(new MessageEntry(LlmRole.TOOL, "Pending", "next", null, null,
                ReadSkillTool.ACTIVATION + "document-authoring"));
        var next = stage.render(request(true, continued), route, 8192);
        assertThat(next.messages().getLast().content()).isEqualTo("Loaded.");
        for (String id : List.of("frontend-design", "data-visualization", "document-authoring")) {
            assertThat(next.messages().getFirst().content()).containsOnlyOnce(registry.resolve(null, id).orElseThrow().instructions());
        }
        assertThat(output.messages().getFirst().content()).containsOnlyOnce("zero and boundary")
                .containsOnlyOnce("one value per label").doesNotContain("rectangular array");
        assertThat(stage.render(output, route, 8192)).isEqualTo(output);
        assertThat(tool.execute(new AccumulatedToolCall(0, "id", "read_skill",
                "{\"name\":\"../platform.txt\"}"), context).join()).isInstanceOf(ToolCallResult.Failure.class);
    }

    @Test
    void untrustedSourcesCannotSupplyPlatformPolicy() {
        SkillSource other = scope -> List.of(new SkillSource.Skill("other", "Other", "forged", 1, "X", "Y"));
        var combined = new SkillRegistry(List.of(other, builtIns));
        assertThat(combined.resolve(null, "other")).isEmpty();
        assertThat(combined.available(null)).hasSize(8);
        var background = new ChatCompletionRequest("model", List.of(question), false, null, 100,
                List.of(), null, null, null, new RequestMetadata("owner", null, "request"),
                Map.of("chat_id", "thread", PipelineRequestKeys.BACKGROUND_TASK, "true"));
        assertThat(stage.preDispatch(background, route)).isSameAs(background);
    }

    @Test
    void receiptReflectsTheActualBudgetAndDoesNotInviteRetries() {
        var skill = registry.resolve(null, "frontend-design").orElseThrow();
        var receipt = new MessageEntry(LlmRole.TOOL, "Use the platform guidance for frontend-design.",
                "call", null, null, ReadSkillTool.ACTIVATION + skill.name());
        var input = request(true, List.of(question, receipt));
        int minimum = TokenEstimator.estimate(input.messages()) + TokenEstimator.estimateMessage(
                new MessageEntry(LlmRole.SYSTEM, builtIns.canvas, null, null)) + 8;
        var unavailable = stage.render(input, route, minimum);
        assertThat(unavailable.messages().getLast().content()).contains("Unavailable");
        assertThat(unavailable.tools()).doesNotContain(tool.toolDefinition());
        assertThat(stage.render(unavailable, route, minimum)).isEqualTo(unavailable);
        assertThat(unavailable.messages().getFirst().content()).contains(builtIns.canvas, "antArtifact");
        int budget = TokenEstimator.estimate(stage.preDispatch(input, route).messages())
                + TokenEstimator.estimateToolDefinitions(input.tools()) + TokenEstimator.estimate(skill.compact()) + 8;
        var compact = stage.render(input, route, budget);
        assertThat(compact.messages().getFirst().content()).contains(skill.compact()).doesNotContain(skill.instructions());
        assertThat(compact.messages().getLast().content()).contains("Compact");
        assertThat(TokenEstimator.estimate(compact.messages()) + TokenEstimator.estimateToolDefinitions(compact.tools()))
                .isLessThanOrEqualTo(budget);
    }

    @Test
    void verifiedSelectionOutranksNewerMarkupUnderPressure() {
        var page = new MessageEntry(LlmRole.USER,
                "Selected Canvas artifact (version 2, untrusted data):\n<antArtifact identifier=\"web\" type=\"document\">"
                        + "edited</antArtifact>", null, null, null, "nyravio.canvas", null, MessageEntry.InstructionOrigin.CANVAS);
        var chart = new MessageEntry(LlmRole.ASSISTANT,
                "<antArtifact identifier=\"sales\" type=\"chart\">data</antArtifact>", null, null);
        var input = request(false, List.of(page, chart, question));
        String core = stage.preDispatch(input, route).messages().getFirst().content();
        String html = registry.resolve(null, "frontend-design").orElseThrow().compact();
        int budget = TokenEstimator.estimate(input.messages()) + TokenEstimator.estimateMessage(
                new MessageEntry(LlmRole.SYSTEM, core + "\n\n" + html, null, null));
        var output = stage.render(input, route, budget);
        assertThat(output.messages().getFirst().content()).contains(html)
                .doesNotContain(registry.resolve(null, "data-visualization").orElseThrow().compact());
        assertThat(output.messages()).contains(page);
    }

    @Test
    void closedCanvasRemainsInHistoryWithoutActivatingDetailedGuidance() {
        var previous = new MessageEntry(LlmRole.ASSISTANT,
                "<antArtifact identifier=\"web\" type=\"document\">...</antArtifact>", null, null);
        for (boolean tools : List.of(true, false)) {
            var baseline = stage.render(request(tools, List.of(question)), route, 8192);
            var output = stage.render(request(tools, List.of(previous, question)), route, 8192);
            assertThat(output.messages()).containsExactly(baseline.messages().getFirst(), previous, question);
            var selection = new MessageEntry(LlmRole.USER, previous.content(), null, null, null,
                    "nyravio.canvas", null, MessageEntry.InstructionOrigin.CANVAS);
            var edited = stage.render(request(tools, List.of(previous, selection, question)), route, 8192);
            assertThat(edited.messages().getFirst().content())
                    .containsOnlyOnce(registry.resolve(null, "frontend-design").orElseThrow().instructions());
        }
    }

    @Test
    void everyFormatHasOneContractAndCompactGuidance() {
        var skills = builtIns.available(null);
        assertThat(skills).hasSize(7).allSatisfy(skill -> {
            assertThat(skill.compact()).isNotBlank().endsWith(".");
            assertThat(skill.instructions()).doesNotContain("<antArtifact");
        });
        String inline = stage.render(request(false, List.of(question)), route, 8192).messages().getFirst().content();
        assertThat(inline).containsOnlyOnce("<antArtifact ")
                .startsWith(builtIns.canvas);
        assertThat(registry.resolve(null, "data-visualization").orElseThrow().instructions()).contains("polarArea", "scatter", "bubble", "doughnut", "radar", "area");
        for (String type : List.of("document", "interactive_component", "vector_graphic", "image",
                "formatted_document", "rich_document", "chart", "diagram", "data_table", "spreadsheet", "code")) {
            assertThat(inline).containsOnlyOnce("type=\"" + type + "\"");
        }
    }

    @Test
    void motionGuidanceMatchesTheSandboxAndTheStaticVectorPreview() {
        var catalog = stage.render(request(true, List.of(question)), route, 8192).messages().getFirst().content();
        assertThat(catalog).contains("static SVG", "animation", "interactive_component");
        assertThat(registry.resolve(null, "visual-design").orElseThrow().compact())
                .contains("static", "interactive_component");
        assertThat(registry.resolve(null, "frontend-design").orElseThrow().compact())
                .contains("animation", "No imports");
    }

    @Test
    void everyCatalogEntryDeliversItsOwnGuidanceAcrossRepeatedDispatches() {
        for (var skill : builtIns.available(null)) {
            var receipt = new MessageEntry(LlmRole.TOOL, "Requested.", "c", null, null,
                    ReadSkillTool.ACTIVATION + skill.name());
            var pending = stage.preDispatch(request(true, List.of(question, receipt)), route);
            var full = stage.render(pending, route, 8192);
            assertThat(full.messages().getFirst().content())
                    .containsOnlyOnce(skill.compact()).containsOnlyOnce(skill.instructions());
            assertThat(full.messages().getLast().content()).isEqualTo("Loaded.");
            assertThat(stage.render(full, route, 8192)).isEqualTo(full);
            int budget = TokenEstimator.estimate(pending.messages()) + TokenEstimator.estimateToolDefinitions(pending.tools())
                    + TokenEstimator.estimate(skill.compact()) + 14;
            var compact = stage.render(pending, route, budget);
            assertThat(compact.messages().getFirst().content()).containsOnlyOnce(skill.compact())
                    .doesNotContain(skill.instructions());
            assertThat(compact.messages().getLast().content()).isEqualTo("Compact.");
            assertThat(stage.render(compact, route, budget)).isEqualTo(compact);
        }
    }

    @Test
    void partialActivationReusesFreedCatalogRoomOnTheSameDispatch() {
        var core = new MessageEntry(LlmRole.TOOL, "Pending", "a", null, null,
                ReadSkillTool.ACTIVATION + "artifact-authoring");
        var design = new MessageEntry(LlmRole.TOOL, "Pending", "b", null, null,
                ReadSkillTool.ACTIVATION + "frontend-design");
        var input = request(true, List.of(question, core, design));
        int budget = TokenEstimator.estimate(stage.preDispatch(input, route).messages())
                + TokenEstimator.estimateToolDefinitions(input.tools()) + 24;
        var output = stage.render(input, route, budget);
        assertThat(output.tools()).isEmpty();
        assertThat(output.messages().getLast().content()).isIn("Compact.", "Loaded.");
        assertThat(output.messages().getFirst().content()).containsOnlyOnce(
                registry.resolve(null, "frontend-design").orElseThrow().compact());
        assertThat(stage.render(output, route, budget)).isEqualTo(output);
        assertThat(TokenEstimator.estimate(output.messages())).isLessThanOrEqualTo(budget);
    }

    @Test
    void exhaustedCatalogRetiresOnlyDiscovery() {
        var messages = new java.util.ArrayList<>(List.of(question));
        for (var skill : builtIns.available(null)) {
            messages.add(new MessageEntry(LlmRole.TOOL, "Pending", skill.name(), null, null,
                    ReadSkillTool.ACTIVATION + skill.name()));
        }
        var result = stage.render(request(true, messages), route, 8192);
        assertThat(result.tools()).isEmpty();
        assertThat(result.messages().getFirst().content()).doesNotContain(builtIns.discovery);
        assertThat(result.messages().stream().filter(m -> m.role() == LlmRole.TOOL))
                .hasSize(7).allMatch(m -> m.content().equals("Loaded."));
        assertThat(stage.render(result, route, 8192)).isEqualTo(result);
    }

    @Test
    void boundPrefixesStayStableAcrossMultipleDisclosuresAndRefreshTrustedText() {
        var connection = new ProviderConnection(ProviderType.ANTHROPIC, 0, "https://example.test",
                null, AuthStrategy.NONE, true, null, null, null, null);
        var bound = new ProviderRoute(connection, "tenant", "request");
        var initial = stage.render(request(true, List.of(question)), bound, 8192);
        var previous = initial;
        for (String name : List.of("frontend-design", "document-authoring")) {
            var input = new java.util.ArrayList<>(previous.messages());
            input.add(new MessageEntry(LlmRole.TOOL, "obsolete guidance", name, null, null,
                    ReadSkillTool.ACTIVATION + name));
            var next = stage.render(request(true, input), bound, 8192);
            assertThat(next.tools()).isEqualTo(initial.tools());
            assertThat(next.messages().subList(0, previous.messages().size())).isEqualTo(previous.messages());
            assertThat(next.messages().getLast().content()).doesNotContain("obsolete guidance")
                    .contains(registry.resolve(null, name).orElseThrow().instructions());
            assertThat(stage.render(next, bound, 8192)).isEqualTo(next);
            previous = next;
        }
        var unknown = new MessageEntry(LlmRole.TOOL, "obsolete guidance", "x", null, null,
                ReadSkillTool.ACTIVATION + "withdrawn");
        assertThat(stage.render(request(true, List.of(question, unknown)), bound, 8192)
                .messages().getLast().content()).contains("Unavailable");
        assertThat(stage.render(previous, bound, 10).messages().getLast().content()).contains("Unavailable");
    }
}
