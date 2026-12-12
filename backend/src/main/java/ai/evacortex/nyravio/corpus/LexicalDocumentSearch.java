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

import ai.evacortex.nyravio.common.MetadataDataSourceProvider;
import java.sql.SQLException;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Component;

@Component
class LexicalDocumentSearch {
    private static final Pattern TERM = Pattern.compile("[\\p{L}\\p{N}_]+");
    private final DocumentChunkRepository chunks;
    private final boolean postgres;

    LexicalDocumentSearch(DocumentChunkRepository chunks, MetadataDataSourceProvider metadata) {
        this.chunks = chunks;
        try (var connection = metadata.get().getConnection()) {
            postgres = "PostgreSQL".equals(connection.getMetaData().getDatabaseProductName());
        } catch (SQLException e) {
            throw new IllegalStateException("Cannot determine document search database", e);
        }
    }

    record Candidates(List<VectorSearchResult> results, boolean capped, boolean scanLimited) {
        Candidates(List<VectorSearchResult> results, boolean capped) {
            this(results, capped, false);
        }
    }
    private record Match(Object[] row, int score) {}

    Candidates search(String tenantId, List<String> corpusIds, String query, int depth, int scanLimit) {
        Set<String> terms = new LinkedHashSet<>();
        var token = TERM.matcher(query.toLowerCase(Locale.ROOT));
        while (terms.size() < 32 && token.find()) {
            if (token.end() - token.start() <= 128) {
                terms.add(token.group());
            }
        }
        if (terms.isEmpty()) {
            return new Candidates(List.of(), false);
        }
        if (postgres) {
            var rows = chunks.findLexicalPostgres(tenantId, corpusIds,
                    String.join(" OR ", terms.stream().map(term -> '"' + term + '"').toList()), depth + 1);
            return new Candidates(rows.stream().limit(depth).map(LexicalDocumentSearch::toCandidate).toList(),
                    rows.size() > depth);
        }

        var rows = chunks.findLexicalWindow(tenantId, corpusIds, PageRequest.of(0, scanLimit + 1));
        var ranked = rows.stream().limit(scanLimit)
                .map(row -> new Match(row, score((String) row[4], terms)))
                .filter(hit -> hit.score() > 0)
                .sorted(Comparator.comparingInt(Match::score).reversed()
                        .thenComparing(hit -> (String) hit.row()[1])
                        .thenComparingInt(hit -> ((Number) hit.row()[3]).intValue()))
                .limit(depth + 1L).toList();
        return new Candidates(ranked.stream().limit(depth).map(hit -> toCandidate(hit.row())).toList(),
                rows.size() > scanLimit || ranked.size() > depth, rows.size() > scanLimit);
    }

    private static int score(String text, Set<String> terms) {
        if (Thread.currentThread().isInterrupted()) {
            throw new java.util.concurrent.CancellationException("Lexical search cancelled");
        }
        var matches = TERM.matcher(text.toLowerCase(Locale.ROOT));
        var found = new java.util.HashSet<String>();
        while (found.size() < terms.size() && matches.find()) {
            String term = matches.group();
            if (terms.contains(term)) {
                found.add(term);
            }
        }
        return found.size();
    }

    private static VectorSearchResult toCandidate(Object[] row) {
        return new VectorSearchResult((String) row[0], (String) row[1], (String) row[2],
                ((Number) row[3]).intValue(), null, null);
    }
}
