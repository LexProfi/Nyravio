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

import ai.evacortex.nyravio.chat.ChatTurnRequestRepository.RecordedAction;
import ai.evacortex.nyravio.llm.ResponseProvenance.*;
import java.util.*;
import tools.jackson.databind.ObjectMapper;

/**
 * Sparse index for the single replaceable turn checkpoint. Offsets count UTF-16 units
 * already delivered before the next whole signed delta. Never index individual tokens.
 */
final class PartialEvidence {
    private static final ObjectMapper JSON = new ObjectMapper();
    private final Map<Integer, Integer> requests = new HashMap<>();
    private final Map<String, Integer> citations = new HashMap<>();
    private final List<Integer> actions = new ArrayList<>();
    private final List<Integer> inherited = new ArrayList<>();

    private final Map<String, Restriction> restrictions = new LinkedHashMap<>();

    private record Restriction(Document dependency, int offset) {}
    private record Index(Map<Integer, Integer> requests, Map<String, Integer> citations,
                         List<Integer> actions, List<Integer> inherited, Map<String, Integer> calls, List<Restriction> overflow) {}

    String checkpoint(Snapshot snapshot, int offset) {
        var refs = snapshot.references();
        var summary = snapshot.summary();
        // Empty initial requests may have emitted no summary before the first tool.
        for (var round : summary.rounds()) requests.putIfAbsent(round.number(), round.number() == 1 ? 0 : offset);
        if (requests.size() > ResponseProvenance.MAX_ROUNDS) {
            requests.keySet().removeIf(n -> summary.rounds().stream().noneMatch(r -> r.number() == n));
        }
        for (var doc : refs.documents()) {
            restrictions.computeIfAbsent(doc.chunk(), key -> new Restriction(
                    new Document(key, doc.version(), doc.length(), List.of(), false), offset));
            if (doc.cited()) citations.putIfAbsent(doc.chunk(), offset);
        }
        while (actions.size() < summary.activity().size()) actions.add(offset);
        while (inherited.size() < refs.inherited().size()) inherited.add(offset);
        var root = JSON.createObjectNode();
        // Eviction may remove the only reference to a protected document. Keep the
        // restriction without pretending to know its final request membership.
        boolean evicted = !summary.rounds().isEmpty() && summary.rounds().getLast().number() > ResponseProvenance.MAX_ROUNDS;
        root.set("prefixIndex", JSON.valueToTree(new Index(requests, citations, actions, inherited,
                snapshot.recordedCalls(), evicted ? List.copyOf(restrictions.values()) : List.of())));
        return ResponseProvenance.write(root, snapshot);
    }

    static String forPrefix(String metadata, int length, List<RecordedAction> ledger) {
        if (metadata == null && ledger.isEmpty()) return null;
        var root = metadata == null ? JSON.createObjectNode() : JSON.readTree(metadata);
        var index = root.has("prefixIndex") ? JSON.treeToValue(root.get("prefixIndex"), Index.class) : null;
        var summary = metadata == null ? new Summary(List.of(), List.of(), List.of(), false)
                : JSON.treeToValue(root.get("provenance"), Summary.class);
        var refs = ResponseProvenance.references(metadata);
        var rounds = summary.rounds().stream().filter(r -> index != null
                && index.requests().getOrDefault(r.number(), Integer.MAX_VALUE) < length).toList();
        var admitted = new HashSet<Integer>();
        var web = new HashSet<Integer>();
        rounds.forEach(r -> {
            admitted.add(r.number());
            web.addAll(r.web());
        });
        var documents = new ArrayList<Document>();
        var inherited = new ArrayList<Document>();
        var chats = new ArrayList<Conversation>();
        if (refs != null) {
            for (var doc : refs.documents()) {
                var seen = doc.rounds().stream().filter(admitted::contains).toList();
                boolean cited = doc.cited() && index != null
                        && index.citations().getOrDefault(doc.chunk(), Integer.MAX_VALUE) < length;
                if (cited || !seen.isEmpty() || (index != null && summary.rounds().isEmpty())) {
                    documents.add(new Document(doc.chunk(), doc.version(), doc.length(), seen, cited));
                }
            }
            for (var chat : refs.conversations()) {
                var seen = chat.rounds().stream().filter(admitted::contains).toList();
                if (!seen.isEmpty()) chats.add(new Conversation(chat.message(), chat.revision(), seen));
            }
            // Legacy checkpoints lack trustworthy offsets. Retain restrictions without asserting membership.
            if (index == null) inherited.addAll(refs.dependencies());
            else {
                for (int i = 0; i < index.inherited().size(); i++) {
                    if (index.inherited().get(i) < length) inherited.add(refs.inherited().get(i));
                }
                if (!index.overflow().isEmpty()) {
                    var visible = new HashSet<String>();
                    documents.forEach(doc -> visible.add(doc.chunk()));
                    for (var restriction : index.overflow()) {
                        if (restriction.offset() < length && !visible.contains(restriction.dependency().chunk())) {
                            inherited.add(restriction.dependency());
                        }
                    }
                }
            }
        }
        var activity = reconcile(summary, index, length, ledger, metadata != null);
        var result = new Summary(summary.web().stream().filter(w -> web.contains(w.index())).toList(),
                rounds, activity, summary.limited() || index == null || activity.size() > summary.activity().size());
        // Consumption covers the whole attempt independently of the retained text.
        var saved = JSON.createObjectNode();
        if (root.has("usage")) saved.set("usage", root.get("usage"));
        return ResponseProvenance.write(saved, new Snapshot(result,
                new References(refs == null ? null : refs.project(), documents, chats, inherited)));
    }

    private static List<Activity> reconcile(Summary summary, Index index, int length,
                                            List<RecordedAction> ledger, boolean hasCheckpoint) {
        var activity = new ArrayList<Activity>();
        for (int i = 0; i < summary.activity().size(); i++) {
            var a = summary.activity().get(i);
            Integer offset = index != null && index.actions() != null && i < index.actions().size()
                    ? index.actions().get(i) : null;
            activity.add(new Activity(a.operation(), a.outcome(), a.round(), a.durationMs(), a.found(),
                    offset == null ? PrefixPosition.UNKNOWN
                            : offset >= length ? PrefixPosition.AFTER : PrefixPosition.WITHIN, a.returned()));
        }
        // Cancellation can suppress the result event after a durable dispatch. Never retry it.
        for (var row : ledger) {
            if (index == null && hasCheckpoint && !summary.activity().isEmpty()) continue;
            Integer position = index == null || index.calls() == null ? null : index.calls().get(row.getCallId());
            boolean changed = row.getChange() != null && Set.of("STORED", "SUPERSEDED", "FORGOTTEN").contains(row.getChange());
            if (position != null) {
                if (changed) {
                    var prior = activity.get(position);
                    activity.set(position, new Activity(prior.operation(), "completed", prior.round(),
                            prior.durationMs(), prior.found(), prior.position(), prior.returned()));
                }
                continue;
            }
            String outcome = changed ? "completed" : switch (row.getState()) {
                case "SUCCEEDED" -> Set.of("remember", "forget").contains(row.getOperation()) ? "unknown" : "completed";
                case "FAILED" -> "failed";
                case "DENIED" -> "denied";
                case "CANCELLED" -> "cancelled";
                default -> "unknown";
            };
            activity.add(new Activity(ResponseProvenance.operation(row.getOperation()), outcome, null, null, 0, PrefixPosition.UNKNOWN));
        }
        return activity;
    }
}
