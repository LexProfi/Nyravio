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
package ai.evacortex.nyravio.context;

import ai.evacortex.nyravio.llm.MessageEntry;
import java.util.List;
import java.util.Map;

public record ContentBlock(
        ContentClass contentClass,
        List<MessageEntry> messages,
        int tokenCount,
        int itemCount,
        double confidence,
        String degradationReason,
        boolean included,
        Map<String, String> metadata
) {

    public ContentBlock(ContentClass contentClass, List<MessageEntry> messages,
                        int tokenCount, int itemCount, double confidence,
                        String degradationReason, boolean included) {
        this(contentClass, messages, tokenCount, itemCount, confidence,
                degradationReason, included, Map.of());
    }
}
