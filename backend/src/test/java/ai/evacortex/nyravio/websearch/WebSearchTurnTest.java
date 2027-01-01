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


import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

class WebSearchTurnTest {
    @Test
    void holdsLaterCitationsAndSharesOnlyWithinOneExecution() {
        var turn = new WebSearchTurn();
        var config = new WebSearchConfig(true, "brave", 5, "ref", null, 10, 300, 300, true);
        assertThat(turn.bind(config)).isTrue();
        assertThat(turn.bind(new WebSearchConfig(true, "tavily", 5, "ref", null, 10, 300, 300, true))).isFalse();
        assertThat(new WebSearchTurn().accepts(config)).isFalse();
        turn.order(List.of("first", "second"));
        var later = turn.inOrder("second", () -> 2);
        assertThat(later).isNotDone();
        var hits = turn.once("ice", SearchResults::empty);
        assertThat(turn.once("ice", () -> { throw new AssertionError(); })).isSameAs(hits);
        assertThat(turn.once("ice 2026", SearchResults::empty)).isNotSameAs(hits);
        assertThat(new WebSearchTurn().once("ice", SearchResults::empty)).isNotSameAs(hits);
        turn.complete("first");
        assertThat(later.join()).isEqualTo(2);
    }

    @Test
    void cleansMixedResultsAndPreservesCodePoints() {
        var rows = new ObjectMapper().readTree("""
                [{"url":"https://user@example.org","title":"private"},
                {"url":"javascript:bad","title":"bad"},
                {"url":"https://example.org/a","title":"<b>Ice</b>","content":"🌍ice"},
                {"url":"https://EXAMPLE.org/a#same","title":"Ice","content":"🌍"}]
                """);
        var hits = SearchResults.read(rows, 5, 1, "url", "content");
        assertThat(hits.hits()).containsExactly(new WebSearchResult("Ice", "https://example.org/a", "🌍"));
        assertThat(BraveSearchAdapter.limitQuery("🌍".repeat(601))).isEqualTo("🌍".repeat(600));
        assertThat(BraveSearchAdapter.limitQuery("ice\u2003".repeat(76))).isEqualTo("ice\u2003".repeat(74) + "ice");
    }

    @Test
    void mapsProviderFailuresWithoutResponseText() {
        for (int status : new int[]{401, 403, 404, 408, 429, 432, 433, 500, 503, 504}) {
            assertThatThrownBy(() -> SearchFailure.checkStatus(status)).isInstanceOfSatisfying(SearchFailure.class,
                    failure -> assertThat(failure.kind()).isEqualTo(switch (status) {
                        case 401, 403 -> SearchFailure.Kind.AUTHORIZATION;
                        case 408, 504 -> SearchFailure.Kind.TIMEOUT;
                        case 429, 432, 433 -> SearchFailure.Kind.RATE_LIMIT;
                        default -> SearchFailure.Kind.UNAVAILABLE;
                    }));
        }
    }

    @Test
    void preservesDifferentSnippetsAtOneAddressWithoutRepeatingIdenticalHits() {
        var rows = new tools.jackson.databind.ObjectMapper().readTree("""
                [{"url":"https://example.org/a","content":"A"},
                 {"url":"https://example.org/a","content":"B"},
                 {"url":"https://example.org/a","content":"A"}]
                """);
        var result = SearchResults.read(rows, 5, 100, "url", "content");
        assertThat(result.returned()).isEqualTo(3);
        assertThat(result.hits()).extracting(WebSearchResult::content).containsExactly("A", "B");
    }
}
