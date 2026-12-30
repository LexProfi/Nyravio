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

import ai.evacortex.nyravio.websearch.WebSearchResult;
import ai.evacortex.nyravio.websearch.SearchFailure;
import java.net.URI;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import tools.jackson.databind.ObjectMapper;

/** One generation only. Evidence is admitted after the provider accepts a filtered request. */
public final class ResponseProvenance {
    public record Web(int index, String url, String title, String content) {}
    public record Activity(String operation, String outcome, int round, Long durationMs, int found) {}
    public record Round(int number, List<Integer> web, int memory, int recalled, int conversations, int documents) {}
    public record Summary(List<Web> web, List<Round> rounds, List<Activity> activity, boolean limited) {}
    public record Document(String chunk, String version, int length, List<Integer> rounds, boolean cited) {}
    public record Conversation(String message, int revision, List<Integer> rounds) {}
    public record References(String project, List<Document> documents, List<Conversation> conversations,
                             List<Document> inherited) {
        public References(String project, List<Document> documents, List<Conversation> conversations) {
            this(project, documents, conversations, List.of());
        }

        public List<Document> dependencies() {
            if (inherited == null || inherited.isEmpty()) return documents;
            return java.util.stream.Stream.concat(documents.stream(), inherited.stream()).distinct().toList();
        }
    }

    public static List<Document> dependencies(String metadata, String project) {
        var refs = references(metadata);
        if (refs == null) return List.of();
        if (!java.util.Objects.equals(project, refs.project()) && !refs.dependencies().isEmpty())
            throw new IllegalStateException("Source scope changed");
        return refs.dependencies();
    }

    // Indirect dependencies restrict reuse without creating citations or direct retrieval rounds.
    private final Set<Document> inherited = new java.util.LinkedHashSet<>();
    public record Snapshot(Summary summary, References references) {}

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final Set<String> OPERATIONS = Set.of("read_skill", "read_artifact", "search_conversations",
            "read_conversation", "search_memory", "remember", "forget", "web_search", "generate_image",
            "file_search", "code_execution", "retrieval");
    private static final java.util.regex.Pattern SERVER = java.util.regex.Pattern.compile(
            "personal::([\\p{L}][\\p{L} .-]{0,31})::[\\w-]+");

    private static String operation(String name) {
        if (name == null) return "action";
        if (OPERATIONS.contains(name)) return name;
        var server = SERVER.matcher(name);
        return server.matches() && !"personal".equals(server.group(1))
                ? "server:" + server.group(1).strip() : "action";
    }

    private final Map<String, Web> sources = new LinkedHashMap<>();
    private final Map<String, List<Integer>> searches = new LinkedHashMap<>();
    private final Map<String, SearchFailure.Kind> searchFailures = new LinkedHashMap<>();
    private final Map<String, Document> documents = new LinkedHashMap<>();
    private final Map<String, Conversation> conversations = new LinkedHashMap<>();
    private final List<Activity> operations = new ArrayList<>();
    private final List<Round> rounds = new ArrayList<>();
    private boolean limited;
    private String project;
    private int number;

    /** The caller key is null for the pre-dispatch search, otherwise the tool call id. */
    public synchronized String format(String key, List<WebSearchResult> hits) {
        List<Integer> ids = new ArrayList<>();
        List<String> blocks = new ArrayList<>();
        for (var hit : hits) {
            URI uri;
            try {
                uri = URI.create(hit.url());
            } catch (RuntimeException invalid) {
                continue;
            }
            if (uri.getHost() == null || uri.getUserInfo() != null || hit.url().length() > 2048
                    || !("https".equalsIgnoreCase(uri.getScheme()) || "http".equalsIgnoreCase(uri.getScheme()))) continue;
            String url = uri.normalize().toString();
            if (!sources.containsKey(url) && sources.size() >= 40) {
                limited = true;
                continue;
            }
            String text = clean(hit.content(), 8192);
            Web source = sources.computeIfAbsent(url, u -> new Web(sources.size() + 1, u,
                    clean(hit.title(), 200).isBlank() ? uri.getHost() : clean(hit.title(), 200), clean(text, 384)));
            if (ids.contains(source.index())) continue;
            ids.add(source.index());
            blocks.add("[" + source.index() + "] " + source.title() + "\nURL: " + url + "\n" + text);
        }
        if (blocks.isEmpty() && !hits.isEmpty()) {
            throw new SearchFailure(
                    SearchFailure.Kind.INVALID_RESPONSE);
        }
        if (searches.size() < 128) searches.put(key, ids);
        else limited = true;
        return String.join("\n\n", blocks);
    }

    private static String clean(String text, int max) {
        return text == null ? "" : text.substring(0, Math.min(text.length(), max)).replaceAll("[\\p{Cntrl}]+", " ");
    }

    public synchronized void activity(String name, String outcome, Long duration, int found) {
        if (operations.size() >= 128) {
            limited = true;
            return;
        }
        operations.add(new Activity(operation(name), outcome, number, duration, found));
    }

    public synchronized void searchFailed(String key, SearchFailure.Kind kind) {
        if (searchFailures.size() < 128) searchFailures.put(key, kind);
    }

    public synchronized void tool(ToolCallResult result, long start, boolean approval) {
        String outcome = switch (result) {
            case ToolCallResult.Denied d -> switch (d.reason()) {
                case "Tool execution was rejected by user" -> "declined";
                case "Tool execution was cancelled", "Tool execution cancelled" -> "cancelled";
                default -> "denied";
            };
            case ToolCallResult.Failure f -> f.errorMessage() != null && f.errorMessage().startsWith("UNKNOWN:")
                    ? "unknown" : "failed";
            case ToolCallResult.ApprovalPending ignored -> "unknown";
            default -> "completed";
        };
        if ("web_search".equals(result.toolName())) {
            var failure = searchFailures.remove(result.toolCallId());
            if (result instanceof ToolCallResult.Failure && failure != null) {
                outcome = failure.name().toLowerCase(java.util.Locale.ROOT);
            }
            if (result instanceof ToolCallResult.Success && searches.getOrDefault(result.toolCallId(), List.of()).isEmpty()) {
                outcome = "empty";
            }
        }
        long elapsed = (System.nanoTime() - start) / 1_000_000;
        activity(result.toolName(), outcome, approval || result instanceof ToolCallResult.Denied ? null : elapsed,
                searches.getOrDefault(result.toolCallId(), List.of()).size());
    }

    public synchronized void workspace(Map<String, Integer> messages) {
        messages.forEach((id, revision) -> {
            if (conversations.size() < 128) conversations.putIfAbsent(id, new Conversation(id, revision, new ArrayList<>()));
            else limited = true;
        });
    }

    synchronized void accepted(ChatCompletionRequest request, int memory) {
        if (request.messages() == null) return;
        number++;
        if (rounds.size() >= 32) {
            limited = true;
            Integer evicted = rounds.removeLast().number();
            documents.values().forEach(d -> d.rounds().remove(evicted));
            conversations.values().forEach(c -> c.rounds().remove(evicted));
        }
        project = request.metadata() == null ? null : request.metadata().projectId();
        var delivered = new java.util.LinkedHashSet<Integer>();
        var recalled = new java.util.HashSet<String>();
        for (var m : request.messages()) {
            if ((m.role() == LlmRole.TOOL && m.toolCallId() != null)
                    || "nyravio.web_search".equals(m.name())) {
                for (int id : searches.getOrDefault(m.toolCallId(), List.of())) {
                    for (Web entry : sources.values()) {
                        if (entry.index() == id && m.content() != null && m.content().contains(
                                "[" + id + "] " + entry.title() + "\nURL: " + entry.url() + "\n")) delivered.add(id);
                    }
                }
            }
            if (m.role() == LlmRole.TOOL && m.name() != null && m.name().startsWith(PipelineRequestKeys.WORKSPACE_RESULT_PREFIX)) {
                var tag = JSON.readTree(m.name().substring(PipelineRequestKeys.WORKSPACE_RESULT_PREFIX.length()));
                String tool = tag.path("tool").asString("");
                if (WorkspaceHistory.MEMORY.equals(tool)) {
                    for (var hit : tag.path("hits")) recalled.add(hit.path("id").asString());
                } else if (WorkspaceHistory.SEARCH.equals(tool) || WorkspaceHistory.READ.equals(tool)) {
                    conversations.values().forEach(ref -> {
                        if (tag.path("revisions").path(ref.message()).asInt(-1) == ref.revision()) mark(ref.rounds());
                    });
                }
            }
            for (var dependency : m.dependencies()) {
                inherited.add(new Document(dependency.chunk(), dependency.version(), dependency.length(), List.of(), false));
            }
            if (m.evidence() == null) continue;
            for (var hit : m.evidence().hits()) {
                if (hit.extractionVersion() == null || hit.sourceOffset() == null) continue;
                if (documents.size() >= DispatchedDocumentEvidence.MAX_TRACKED_CHUNKS && !documents.containsKey(hit.chunkId())) {
                    limited = true;
                    continue;
                }
                String text = m.evidence().admittedText(hit);
                var ref = documents.computeIfAbsent(hit.chunkId(), k -> new Document(k, hit.extractionVersion(),
                        text.codePointCount(0, text.length()), new ArrayList<>(), false));
                mark(ref.rounds());
            }
        }
        rounds.add(new Round(number, List.copyOf(delivered), memory, recalled.size(),
                (int) conversations.values().stream().filter(c -> c.rounds().contains(number)).count(),
                (int) documents.values().stream().filter(d -> d.rounds().contains(number)).count()));
    }

    private void mark(List<Integer> seen) {
        if (!seen.contains(number)) seen.add(number);
    }

    synchronized void cite(String chunk) {
        documents.computeIfPresent(chunk, (k, d) -> new Document(k, d.version(), d.length(), d.rounds(), true));
    }

    synchronized Snapshot snapshot() {
        if (operations.isEmpty() && inherited.isEmpty() && documents.isEmpty() && sources.isEmpty()
                && conversations.values().stream().noneMatch(c -> !c.rounds().isEmpty())
                && rounds.stream().noneMatch(r -> r.memory() > 0 || r.recalled() > 0)) return null;
        var docs = documents.values().stream().filter(d -> !d.rounds().isEmpty() || d.cited()).map(d -> new Document(d.chunk(), d.version(), d.length(),
                List.copyOf(d.rounds()), d.cited())).toList();
        var chats = conversations.values().stream().filter(c -> !c.rounds().isEmpty()).map(c -> new Conversation(c.message(), c.revision(),
                List.copyOf(c.rounds()))).toList();
        return new Snapshot(new Summary(List.copyOf(sources.values()), List.copyOf(rounds), List.copyOf(operations), limited),
                new References(project, docs, chats, List.copyOf(inherited)));
    }

    // Filter only at the SSE boundary. Citation-only changes must still reach persistence.
    static java.util.function.Predicate<StreamEvent> changedSummary() {
        return new java.util.function.Predicate<>() {
            private Summary previous;

            public boolean test(StreamEvent event) {
                if (!(event instanceof StreamEvent.ProvenanceEvent proof)) return true;
                if (proof.snapshot().summary().equals(previous)) return false;
                previous = proof.snapshot().summary();
                return true;
            }
        };
    }

    static String checkpoint(Snapshot snapshot, Map<String, Integer> starts) {
        var root = JSON.createObjectNode();
        root.set("citationStarts", JSON.valueToTree(starts));
        return write(root, snapshot);
    }

    static References references(String metadata) {
        if (metadata == null || !metadata.contains("\"privateReferences\"")) return null;
        return JSON.treeToValue(JSON.readTree(metadata).get("privateReferences"), References.class);
    }

    static String forPrefix(String metadata, int characters) {
        if (metadata == null) return null;
        var root = (tools.jackson.databind.node.ObjectNode) JSON.readTree(metadata);
        var starts = root.get("citationStarts");
        root.remove("citationStarts");
        for (var doc : root.path("privateReferences").path("documents")) {
            if (doc.path("cited").asBoolean() && (starts == null
                    || starts.path(doc.path("chunk").asString()).asInt(Integer.MAX_VALUE) >= characters)) {
                ((tools.jackson.databind.node.ObjectNode) doc).put("cited", false);
            }
        }
        return JSON.writeValueAsString(root);
    }

    static String store(String existing, Snapshot snapshot) {
        if (snapshot == null) return existing;
        var root = existing == null ? JSON.createObjectNode() : (tools.jackson.databind.node.ObjectNode) JSON.readTree(existing);
        return write(root, snapshot);
    }

    private static String write(tools.jackson.databind.node.ObjectNode root, Snapshot snapshot) {
        root.set("provenance", JSON.valueToTree(snapshot.summary()));
        root.set("privateReferences", JSON.valueToTree(snapshot.references()));
        return JSON.writeValueAsString(root);
    }
}
