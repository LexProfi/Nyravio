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
package ai.evacortex.nyravio.memory;

import java.text.Normalizer;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/** Boundary-preserving lexical features shared by recall and description matching. */
public final class MemoryTerms {
    private static final Pattern TERM = Pattern.compile(
            "\\.?[\\p{L}\\p{N}][\\p{L}\\p{M}\\p{N}]*(?:[._-][\\p{L}\\p{N}]+)*(?:\\+\\+|#)?");
    private static final Set<String> COMMON = Set.of(
            "a", "an", "and", "the", "or", "to", "of", "with", "on", "is", "in", "for", "it",
            "where", "when", "who", "which", "how", "what", "can", "do", "my", "you", "me", "i", "please", "hello", "hi", "thanks", "thank",
            "я", "мне", "меня", "мой", "моя", "где", "когда", "кто", "как", "что", "это", "и", "или", "на", "в", "с", "у",
            "для", "по", "из", "ли", "могу", "можно", "ты", "вы", "привет", "здравствуйте", "спасибо", "пожалуйста");

    private MemoryTerms() {}

    static Set<String> words(String input) {
        var words = new HashSet<String>();
        var matcher = TERM.matcher(Normalizer.normalize(input, Normalizer.Form.NFC).toLowerCase(Locale.ROOT));
        while (matcher.find()) words.add(matcher.group());
        return words;
    }

    // A compact label before a value separator provides subject evidence.
    // Only its final word qualifies, so modifiers shared by unrelated fields
    // cannot identify the field on their own.
    static boolean isFieldHead(String content, String word) {
        String normalized = Normalizer.normalize(content, Normalizer.Form.NFC);
        var matcher = TERM.matcher(normalized);
        for (int i = 0; i < 4 && matcher.find(); i++) {
            int end = matcher.end();
            String text = matcher.group();
            while (end < normalized.length() && Character.isWhitespace(normalized.charAt(end))) end++;
            if (end < normalized.length() && ":=—".indexOf(normalized.charAt(end)) >= 0) {
                return end + 1 < normalized.length() && text.toLowerCase(Locale.ROOT).equals(word);
            }
        }
        return false;
    }

    static Set<String> anchors(String text) {
        var result = new HashSet<String>();
        var matcher = TERM.matcher(Normalizer.normalize(text, Normalizer.Form.NFC));
        while (matcher.find()) {
            String token = matcher.group();
            if (token.codePoints().anyMatch(c -> !Character.isLetter(c))
                    || token.codePoints().skip(matcher.start() == 0 ? 1 : 0).anyMatch(Character::isUpperCase)) {
                result.add(token.toLowerCase(Locale.ROOT));
            }
        }
        result.removeAll(COMMON);
        return result;
    }

    /** Two evidence channels. Never embed a previous turn as part of the current request. */
    public record Query(String current, String topic) {
        public Query {
            current = bounded(current);
            topic = current.isBlank() || current.length() > 160 || !anchors(current).isEmpty()
                    || query(current).size() > 6 ? "" : topic;
        }

        Set<String> candidates() {
            var terms = query(current);
            if (!terms.isEmpty() && !topic.isEmpty()) terms.addAll(query(topic));
            return terms;
        }
    }

    /** Bound search parameters only. The prompt always retains the original turn. */
    public static String bounded(String input) {
        if (input.length() <= 2048) return input;
        int end = 2048;
        while (end > 0 && !Character.isWhitespace(input.charAt(end))) end--;
        return input.substring(0, end);
    }

    static Set<String> query(String input) {
        var words = words(bounded(input));
        words.removeAll(COMMON);
        if (words.size() > 64) return words.stream().sorted().limit(64)
                .collect(java.util.stream.Collectors.toCollection(java.util.LinkedHashSet::new));
        return words;
    }
}
