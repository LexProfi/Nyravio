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
package ai.evacortex.nyravio.websearch;

import java.net.URI;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import tools.jackson.databind.JsonNode;

/** Normalize untrusted provider records before applying the result limit. */
public record SearchResults(int returned, List<WebSearchResult> hits) {
    public SearchResults {
        hits = List.copyOf(hits);
    }

    static SearchResults empty() { return new SearchResults(0, List.of()); }
    boolean isEmpty() { return hits.isEmpty(); }

    private record Fragment(String address, String title, String content) {}

    static String truncate(String value, int limit) {
        if (value == null || limit <= 0) return "";
        return value.codePointCount(0, value.length()) <= limit ? value
                : value.substring(0, value.offsetByCodePoints(0, limit));
    }

    private static String plain(JsonNode node, int limit) {
        if (node == null || !node.isString()) return "";
        String input = truncate(node.asString(), limit * 4);
        String text = org.jsoup.Jsoup.parseBodyFragment(input).text();
        return truncate(text.replaceAll("[\\p{Cntrl}\\u202a-\\u202e\\u2066-\\u2069]+", " ").strip(), limit);
    }

    static SearchResults read(JsonNode rows, int count, int length, String link, String snippet) {
        if (rows == null || !rows.isArray()) throw new SearchFailure(SearchFailure.Kind.INVALID_RESPONSE);
        var hits = new LinkedHashMap<Fragment, WebSearchResult>();
        for (JsonNode row : rows) {
            if (hits.size() >= count) break;
            var field = row.get(link);
            if (field == null || !field.isString() || field.asString().length() > 2048) continue;
            try {
                URI uri = URI.create(field.asString().strip()).normalize();
                if (uri.getHost() == null || uri.getRawUserInfo() != null || uri.getPort() > 65535
                        || !("https".equalsIgnoreCase(uri.getScheme()) || "http".equalsIgnoreCase(uri.getScheme()))) continue;
                String url = uri.toString();
                String key = uri.getScheme().toLowerCase(Locale.ROOT) + "://" + uri.getRawAuthority().toLowerCase(Locale.ROOT)
                        + uri.getRawPath() + (uri.getRawQuery() == null ? "" : "?" + uri.getRawQuery());
                String title = plain(row.get("title"), 200);
                String content = plain(row.get(snippet), length);
                if (title.isBlank() && content.isBlank()) continue;
                if (title.isBlank()) title = uri.getHost();
                hits.putIfAbsent(new Fragment(key, title, content), new WebSearchResult(title, url, content));
            } catch (IllegalArgumentException malformed) {
                // One invalid URL must not suppress usable neighbours.
            }
        }
        if (hits.isEmpty() && !rows.isEmpty()) throw new SearchFailure(SearchFailure.Kind.INVALID_RESPONSE);
        return new SearchResults(rows.size(), List.copyOf(hits.values()));
    }
}
