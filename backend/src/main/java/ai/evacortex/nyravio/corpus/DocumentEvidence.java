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
package ai.evacortex.nyravio.corpus;

import ai.evacortex.nyravio.context.TokenEstimator;
import ai.evacortex.nyravio.llm.LlmRole;
import ai.evacortex.nyravio.llm.MessageEntry;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

public record DocumentEvidence(String tenantId, List<VectorSearchResult> hits, boolean selected,
                               Set<String> rejected, Map<String, Integer> admittedEnds, String template, String diagnostic) {
    public static final String REJECTED_AUX_KEY = "nyravio.rejected_document_evidence";
    static final int MAX_CANDIDATES = 50;
    static final String EMPTY_TOOL_RESULT = "No document evidence is available for this dispatch.";

    public DocumentEvidence {
        rejected = Set.copyOf(rejected);
        admittedEnds = Map.copyOf(admittedEnds);
        hits = List.copyOf(hits.stream().limit(MAX_CANDIDATES).toList());
    }

    public static DocumentEvidence tool(String tenantId, List<VectorSearchResult> hits) {
        return tool(tenantId, hits, "From \"%s\" [%s]: %s", null);
    }

    public static DocumentEvidence tool(String tenantId, List<VectorSearchResult> hits,
                                        String template, String diagnostic) {
        return new DocumentEvidence(tenantId, hits, false, Set.of(), Map.of(), template, diagnostic);
    }

    public DocumentEvidence withCandidates(List<VectorSearchResult> allowed) {
        return tool(tenantId, allowed, template, diagnostic);
    }

    static MessageEntry automatic(String tenantId, List<VectorSearchResult> hits, int budget, String template) {
        var evidence = new DocumentEvidence(tenantId, hits, false, Set.of(), Map.of(), template, null);
        var message = new MessageEntry(LlmRole.USER, "", null, null, null,
                RetrievedKnowledgeProvider.RETRIEVAL_BLOCK_NAME, evidence);
        return evidence.select(message, budget);
    }

    MessageEntry select(MessageEntry message, int budget) {
        List<VectorSearchResult> ordered = new ArrayList<>();
        List<VectorSearchResult> repeated = new ArrayList<>();
        Set<String> files = new HashSet<>();
        for (var hit : hits) {
            (files.add(hit.fileId()) ? ordered : repeated).add(hit);
        }
        ordered.addAll(repeated);
        List<VectorSearchResult> admitted = new ArrayList<>();
        VectorSearchResult oversized = null;
        Set<String> chunks = new HashSet<>();
        for (var hit : ordered) {
            if (!chunks.add(identity(hit)) || admitted.stream().anyMatch(existing -> overlaps(existing, hit))) {
                continue;
            }
            admitted.add(hit);
            if (TokenEstimator.estimateMessage(render(message, admitted)) > budget) {
                admitted.removeLast();
                if (oversized == null) {
                    oversized = hit;
                }
            }
        }
        Map<String, Integer> ends = Map.of();
        if (admitted.isEmpty() && oversized != null) {
            int low = 0;
            int high = oversized.textContent().codePointCount(0, oversized.textContent().length());
            while (low < high) {
                int middle = low + (high - low + 1) / 2;
                int end = oversized.textContent().offsetByCodePoints(0, middle);
                var attempt = new DocumentEvidence(tenantId, hits, true, Set.of(), Map.of(oversized.chunkId(), end), template, diagnostic);
                if (TokenEstimator.estimateMessage(attempt.render(message, List.of(oversized))) <= budget) {
                    low = middle;
                } else {
                    high = middle - 1;
                }
            }
            if (low >= 16) {
                admitted.add(oversized);
                ends = Map.of(oversized.chunkId(), oversized.textContent().offsetByCodePoints(0, low));
            }
        }
        Set<String> omitted = new HashSet<>(chunks);
        admitted.forEach(hit -> omitted.remove(identity(hit)));
        return new DocumentEvidence(tenantId, hits, true, omitted, ends, template, diagnostic).render(message, admitted);
    }

    static boolean overlaps(VectorSearchResult first, VectorSearchResult second) {
        if (!first.fileId().equals(second.fileId()) || first.extractionVersion() == null
                || !first.extractionVersion().equals(second.extractionVersion())
                || first.sourceOffset() == null || second.sourceOffset() == null) {
            return false;
        }
        int firstEnd = first.sourceOffset() + first.textContent().codePointCount(0, first.textContent().length());
        int secondEnd = second.sourceOffset() + second.textContent().codePointCount(0, second.textContent().length());
        return first.sourceOffset() < secondEnd && second.sourceOffset() < firstEnd;
    }

    public MessageEntry render(MessageEntry message, List<VectorSearchResult> admitted) {
        if (admitted.isEmpty()) {
            return message.role() == LlmRole.TOOL
                    ? new MessageEntry(LlmRole.TOOL, EMPTY_TOOL_RESULT, message.toolCallId(), null)
                    : null;
        }
        StringBuilder body = new StringBuilder(RetrievedKnowledgeProvider.RETRIEVAL_BOUNDARY_PREFIX)
                .append("\n").append(RetrievedKnowledgeProvider.RETRIEVAL_BEGIN).append("\n");
        if (diagnostic != null) {
            body.append("[Knowledge search partial: ").append(diagnostic).append("]\n");
        }
        for (var hit : admitted) {
            if (hit.extractionVersion() != null && hit.sourceOffset() != null) {
                body.append("\nCite this excerpt using [[evidence:").append(hit.chunkId()).append("]].");
            }
            body.append("\n").append(formatAttribution(template, hit.corpusName() == null ? hit.corpusId() : hit.corpusName(),
                    hit.fileName() == null ? hit.fileId() : hit.fileName(), admittedText(hit)));
            if (hit.fileName() != null) {
                body.append(" [Source file: ").append(hit.fileId()).append("]");
            }
            if (admittedEnds.containsKey(hit.chunkId())) {
                body.append(" [truncated]");
            }
            body.append("\n");
        }
        return new MessageEntry(message.role(), body.append(RetrievedKnowledgeProvider.RETRIEVAL_END).toString(), message.toolCallId(), message.toolCalls(),
                null, message.name(), new DocumentEvidence(tenantId, admitted, true, rejected, admittedEnds, template, diagnostic));
    }
    static String formatAttribution(String template, String corpus, String file, String text) {
        String formatted = String.format(java.util.Locale.ROOT, template, corpus, file, text);
        return formatted.contains(text) ? formatted : formatted + "\n" + text;
    }

    public static String identity(VectorSearchResult hit) {
        if (hit.extractionVersion() == null || hit.sourceOffset() == null) {
            return hit.chunkId();
        }
        return hit.fileId() + '/' + hit.extractionVersion() + '/' + hit.sourceOffset() + '/'
                + hit.textContent().codePointCount(0, hit.textContent().length());
    }

    public String admittedText(VectorSearchResult hit) {
        int end = admittedEnds.getOrDefault(hit.chunkId(), hit.textContent().length());
        return hit.textContent().substring(0, end);
    }
}
