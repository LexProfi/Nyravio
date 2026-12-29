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
import ai.evacortex.nyravio.llm.ChatCompletionRequest;
import ai.evacortex.nyravio.llm.LlmRole;
import ai.evacortex.nyravio.llm.MessageEntry;
import ai.evacortex.nyravio.llm.PipelineStage;
import ai.evacortex.nyravio.llm.ProviderRoute;
import ai.evacortex.nyravio.llm.StageCategory;
import ai.evacortex.nyravio.llm.ToolDefinition;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import org.springframework.stereotype.Service;

@Service
public final class SkillDisclosure implements PipelineStage {
    private static final String UNAVAILABLE = "Unavailable. Do not retry.";
    static final String BLOCK = "nyravio.platform";
    private final SkillRegistry registry;
    private final BuiltInSkills builtIns;

    SkillDisclosure(SkillRegistry registry, BuiltInSkills builtIns) {
        this.registry = registry;
        this.builtIns = builtIns;
    }

    @Override public int priority() { return 13; }
    @Override public StageCategory category() { return StageCategory.REQUIRED; }

    static boolean interactive(ChatCompletionRequest request) {
        return request.responseFormat() == null && !request.isBackgroundTask() && request.metadata() != null && request.metadata().userId() != null
                && request.auxiliaryFields() != null && request.auxiliaryFields().get("chat_id") != null;
    }

    @Override
    public ChatCompletionRequest preDispatch(ChatCompletionRequest request, ProviderRoute route) {
        return interactive(request) ? render(request, route, 0) : request;
    }

    public ChatCompletionRequest render(ChatCompletionRequest request, ProviderRoute route, int budget) {
        if (!interactive(request)) return request;
        var scope = new SkillSource.Scope(route.tenantId(), request.metadata().userId(),
                request.metadata().projectId(), request.auxiliaryFields().get("chat_id"));
        var skills = registry.available(scope).stream().filter(e -> e.trust() == SkillRegistry.Trust.PLATFORM)
                .map(SkillRegistry.Entry::skill).toList();
        var messages = new ArrayList<MessageEntry>();
        boolean stable = route.requiresStablePrefix();
        var active = new LinkedHashSet<String>();
        var unavailable = new LinkedHashSet<String>();
        LlmRole role = LlmRole.SYSTEM;
        for (var message : request.messages()) {
            if (message.origin() == MessageEntry.InstructionOrigin.PLATFORM
                    && (message.role() == LlmRole.SYSTEM || message.role() == LlmRole.DEVELOPER)) {
                role = message.role();
                continue;
            }
            String name = activation(message);
            if (name != null) {
                if (!stable) active.add(name);
                // Reserve the longest outcome before deciding which guidance fits.
                if (UNAVAILABLE.equals(message.content())) unavailable.add(name);
                if (budget > 0) message = receipt(message, UNAVAILABLE);
            }
            messages.add(message);
        }
        List<ToolDefinition> tools = request.supportsTools() ? request.tools() : List.of();
        boolean discovery = tools != null && tools.stream().anyMatch(t -> ReadSkillTool.NAME.equals(t.name()));
        if (discovery && skills.stream().allMatch(skill -> active.contains(skill.name()))) {
            tools = withoutDiscovery(tools);
            discovery = false;
        }
        StringBuilder instructions = new StringBuilder(builtIns.canvas);
        int room = budget - TokenEstimator.estimate(messages) - TokenEstimator.estimateToolDefinitions(tools);
        String selection = selectedArtifact(messages);
        int catalogStart = instructions.length();
        if (discovery) {
            instructions.append("\n\n").append(builtIns.discovery);
            for (var skill : skills) {
                if (!active.contains(skill.name())) {
                    instructions.append("\n").append(skill.name()).append(" — ").append(skill.description());
                }
            }
        }
        if (budget > 0 && discovery && !fits(instructions.toString(), room)) {
            tools = withoutDiscovery(tools);
            instructions.setLength(catalogStart);
            room = budget - TokenEstimator.estimate(messages) - TokenEstimator.estimateToolDefinitions(tools);
            discovery = false;
        }
        boolean fallback = !discovery && active.isEmpty()
                && !(stable && messages.stream().anyMatch(m -> activation(m) != null));
        boolean inlineVisuals = "true".equals(request.auxiliaryFields().get("inline_visualizations"));
        // The inline examples already define chart data and Mermaid. Reserve the selected
        // artifact's own contract for edits and spend only remaining space on new formats.
        if (fallback && inlineVisuals && selection.isEmpty()) {
            append(instructions, builtIns.formats, room);
        }

        var delivered = new HashMap<String, String>();
        var candidates = skills.stream()
                .filter(s -> !unavailable.contains(s.name()))
                .filter(s -> active.contains(s.name()) || matchesArtifact(s, selection)
                        || fallback && !inlineVisuals && !s.name().equals("artifact-authoring"))
                .sorted(Comparator.comparing((SkillSource.Skill s) -> !active.contains(s.name()))
                        .thenComparing(s -> !matchesArtifact(s, selection)))
                .toList();
        // If discovery crowds out a requested contract, reclaim both the catalog
        // and its tool schema, then allocate compact contracts again before detail.
        while (true) {
            for (var skill : candidates) {
                if (append(instructions, skill.compact(), room)) delivered.put(skill.name(), "Compact.");
            }
            if (budget <= 0 || !discovery || delivered.keySet().containsAll(active)) break;
            discovery = false;
            tools = withoutDiscovery(tools);
            instructions.setLength(catalogStart);
            delivered.clear();
            room = budget - TokenEstimator.estimate(messages) - TokenEstimator.estimateToolDefinitions(tools);
        }
        if (!selection.isEmpty()) {
            append(instructions, "For a requested change to the selected current, complete version, "
                    + "use <antArtifact> with the same identifier and type. Preserve the actual body format, using language=\"markdown\" even for legacy Markdown documents. "
                    + "Return the entire revised body including manual edits, then </antArtifact>. "
                    + "No code fence around a revision. Explain or show source in chat without revising. "
                    + "Use a new identifier for a separate alternative.", room);
        }
        // Under hard compression keep the selected format, but leave optional design
        // detail out of the fallback. Explicitly requested skills still take priority.
        boolean compactSelection = fallback && messages.stream()
                .anyMatch(m -> m.origin() == MessageEntry.InstructionOrigin.CONTEXT_PRESSURE);
        for (var skill : candidates) {
            if ((active.contains(skill.name()) || !compactSelection && matchesArtifact(skill, selection))
                    && delivered.containsKey(skill.name()) && append(instructions, skill.instructions(), room)) {
                delivered.put(skill.name(), "Loaded.");
            }
        }
        if (stable) {
            if (discovery && budget > 0) {
                int remaining = room - TokenEstimator.estimateMessage(new MessageEntry(
                        LlmRole.SYSTEM, instructions.toString(), null, null));
                discloseInResults(messages, skills, unavailable, remaining);
            }
            return withBlock(request, role, messages, instructions, tools);
        }
        messages.replaceAll(message -> {
            String name = activation(message);
            return name != null && delivered.containsKey(name) ? receipt(message, delivered.get(name)) : message;
        });
        return withBlock(request, role, messages, instructions, tools);
    }

    // Keep the discovery catalogue stable. Only server-tagged results can receive platform
    // guidance, in call order. Rebuild them from the current registry at every dispatch.
    private static void discloseInResults(List<MessageEntry> messages, List<SkillSource.Skill> skills,
                                          java.util.Set<String> unavailable, int remaining) {
        var loaded = new java.util.HashSet<String>();
        for (int i = 0; i < messages.size(); i++) {
            var message = messages.get(i);
            String name = activation(message);
            if (name == null || unavailable.contains(name)) continue;
            var skill = skills.stream().filter(s -> s.name().equals(name)).findFirst().orElse(null);
            if (skill == null) continue;
            if (loaded.contains(name)) {
                messages.set(i, receipt(message, "Already loaded."));
                continue;
            }
            for (String text : List.of(skill.compact() + "\n\n" + skill.instructions(), skill.compact())) {
                var result = receipt(message, text);
                int cost = TokenEstimator.estimateMessage(result) - TokenEstimator.estimateMessage(message);
                if (cost <= remaining) {
                    messages.set(i, result);
                    remaining -= cost;
                    loaded.add(name);
                    break;
                }
            }
        }
    }

    private static List<ToolDefinition> withoutDiscovery(List<ToolDefinition> tools) {
        return tools.stream().filter(t -> !ReadSkillTool.NAME.equals(t.name())).toList();
    }

    private static ChatCompletionRequest withBlock(ChatCompletionRequest request, LlmRole role, List<MessageEntry> messages,
                                                    StringBuilder instructions, List<ToolDefinition> tools) {
        int index = 0;
        while (index < messages.size() && messages.get(index).role() == LlmRole.SYSTEM) index++;
        messages.add(index, new MessageEntry(role, instructions.toString(), null, null, null, BLOCK, null,
                MessageEntry.InstructionOrigin.PLATFORM));
        return new ChatCompletionRequest(request.modelIdentifier(), List.copyOf(messages), request.streaming(),
                request.samplingParameters(), request.maxOutputTokens(), tools, request.responseFormat(),
                request.thinkingBudget(), request.routingHints(), request.metadata(), request.auxiliaryFields());
    }

    private static boolean fits(String instructions, int room) {
        return TokenEstimator.estimateMessage(new MessageEntry(LlmRole.SYSTEM, instructions, null, null)) <= room;
    }

    private static boolean append(StringBuilder block, String text, int room) {
        String addition = "\n\n" + text;
        if (room <= 0 || !fits(block.toString() + addition, room)) return false;
        block.append(addition);
        return true;
    }

    private static String activation(MessageEntry message) {
        return message.role() == LlmRole.TOOL && message.name() != null
                && message.name().startsWith(ReadSkillTool.ACTIVATION)
                ? message.name().substring(ReadSkillTool.ACTIVATION.length()) : null;
    }

    private static MessageEntry receipt(MessageEntry message, String status) {
        return new MessageEntry(LlmRole.TOOL, status, message.toolCallId(), null, null, message.name());
    }

    private static String selectedArtifact(List<MessageEntry> messages) {
        for (var message : messages) {
            if (message.origin() != MessageEntry.InstructionOrigin.CANVAS) continue;
            String text = message.content();
            int start = text.indexOf("<antArtifact ");
            int end = text.indexOf('>', start);
            if (start >= 0 && end > start) return text.substring(start, end);
        }
        return "";
    }

    private static boolean matchesArtifact(SkillSource.Skill skill, String tag) {
        if (tag.isEmpty()) return false;
        return switch (skill.name()) {
            case "frontend-design" -> tag.contains("type=\"document\"") || tag.contains("type=\"interactive_component\"");
            case "visual-design" -> tag.contains("type=\"vector_graphic\"") || tag.contains("type=\"image\"");
            case "data-visualization" -> tag.contains("type=\"chart\"") || tag.contains("type=\"diagram\"")
                    || tag.contains("type=\"data_table\"");
            case "document-authoring" -> tag.contains("type=\"rich_document\"") || tag.contains("type=\"formatted_document\"");
            case "spreadsheet-authoring" -> tag.contains("type=\"spreadsheet\"");
            case "code-authoring" -> tag.contains("type=\"code\"");
            default -> false;
        };
    }
}
