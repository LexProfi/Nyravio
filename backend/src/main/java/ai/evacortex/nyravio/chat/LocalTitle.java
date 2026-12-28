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
package ai.evacortex.nyravio.chat;

import java.util.regex.Pattern;

public final class LocalTitle {
    public static final int LIMIT = 56;
    private static final Pattern MARKERS = Pattern.compile(
            "(?m)^\\h*(?:#{1,6}|>|[-+*])\\h+|`{3,}[\\w.+-]*|~{3,}|\\*\\*|__|`");
    private static final Pattern SPACE = Pattern.compile("(?U)\\s+");
    private static final Pattern GRAPHEME = Pattern.compile("\\X");

    private LocalTitle() {}

    public static String from(String content) {
        if (content == null || content.isBlank()) return null;
        String text = SPACE.matcher(MARKERS.matcher(content).replaceAll("")).replaceAll(" ").strip();
        if (text.isBlank()) text = SPACE.matcher(content).replaceAll(" ").strip();
        if (text.isEmpty()) return null;
        var clusters = GRAPHEME.matcher(text);
        int end = 0;
        int points = 0;
        for (int i = 0; i < LIMIT && clusters.find(); i++) {
            points += text.codePointCount(end, clusters.end());
            if (points > 500) break;
            end = clusters.end();
        }
        return end == 0 ? "…" : text.substring(0, end).stripTrailing();
    }
}
