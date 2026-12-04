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

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Splits text at paragraph boundaries (double newlines, or a newline followed
 * by indentation). Paragraphs exceeding the target chunk size are sub-split
 * at sentence boundaries.
 *
 * <p>This class is stateless and thread-safe.
 */
final class ParagraphChunker implements Chunker {

    static final ParagraphChunker INSTANCE = new ParagraphChunker();

    /**
     * Matches paragraph separators: two or more consecutive newlines (with
     * optional whitespace between/after them), or a single newline followed
     * by indentation (2+ spaces or tab) before non-whitespace content.
     * The indentation whitespace is consumed so the next paragraph starts
     * at the first non-whitespace character.
     */
    private static final Pattern PARAGRAPH_BREAK = Pattern.compile(
            "\\n[ \\t]*\\n[\\n \\t]*|\\n(?:[ \\t]{2,}|\\t+)(?=\\S)");

    private ParagraphChunker() {}

    @Override
    public List<TextChunk> chunk(String text, int targetSize, int overlap) {
        List<ParagraphSpan> paragraphs = splitIntoParagraphs(text);
        if (paragraphs.isEmpty()) {
            return List.of();
        }

        List<TextChunk> chunks = new ArrayList<>();
        int chunkIndex = 0;
        int cpBase = 0;
        int lastCharPos = 0;

        for (ParagraphSpan para : paragraphs) {
            cpBase += text.codePointCount(lastCharPos, para.start());
            lastCharPos = para.start();

            String content = text.substring(para.start(), para.end());
            if (content.isBlank()) {
                cpBase += content.codePointCount(0, content.length());
                lastCharPos = para.end();
                continue;
            }

            int contentCp = content.codePointCount(0, content.length());

            if (content.length() <= targetSize) {
                chunks.add(new TextChunk(chunkIndex++, content, para.start(),
                        content.length(), cpBase, cpBase + contentCp));
            } else {
                // Sub-split oversized paragraph at sentence boundaries.
                // SentenceChunker returns code point offsets relative to
                // `content`; offset them to the full document position.
                List<TextChunk> subChunks = SentenceChunker.INSTANCE.chunk(
                        content, targetSize, 0);
                for (TextChunk sub : subChunks) {
                    chunks.add(new TextChunk(
                            chunkIndex++,
                            sub.content(),
                            para.start() + sub.charOffset(),
                            sub.charLength(),
                            cpBase + sub.startCodepoint(),
                            cpBase + sub.endCodepoint()));
                }
            }

            cpBase += contentCp;
            lastCharPos = para.end();
        }
        return chunks;
    }

    private static List<ParagraphSpan> splitIntoParagraphs(String text) {
        List<ParagraphSpan> paragraphs = new ArrayList<>();
        Matcher matcher = PARAGRAPH_BREAK.matcher(text);
        int start = 0;

        while (matcher.find()) {
            if (matcher.start() > start) {
                paragraphs.add(new ParagraphSpan(start, matcher.start()));
            }
            start = matcher.end();
        }

        if (start < text.length()) {
            paragraphs.add(new ParagraphSpan(start, text.length()));
        }
        return paragraphs;
    }

    record ParagraphSpan(int start, int end) {}
}
