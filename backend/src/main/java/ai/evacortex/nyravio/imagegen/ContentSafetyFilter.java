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
package ai.evacortex.nyravio.imagegen;

import java.util.List;
import java.util.Locale;
import org.springframework.stereotype.Service;

@Service
public class ContentSafetyFilter {

    public record FilterResult(boolean allowed, String reason) {

        static FilterResult pass() {
            return new FilterResult(true, null);
        }

        static FilterResult reject(String reason) {
            return new FilterResult(false, reason);
        }
    }

    public FilterResult checkPrompt(String prompt,
                                     ImageGenerationConfig config) {
        if (!config.safetyEnabled()) {
            return FilterResult.pass();
        }

        if (prompt == null || prompt.isBlank()) {
            return FilterResult.reject(
                    "Image generation prompt must not be empty");
        }

        List<String> blocklist = config.safetyBlocklist();
        if (blocklist == null || blocklist.isEmpty()) {
            return FilterResult.pass();
        }

        String lowerPrompt = prompt.toLowerCase(Locale.ROOT);
        for (String blocked : blocklist) {
            if (blocked == null || blocked.isBlank()) {
                continue;
            }
            String lowerBlocked = blocked.toLowerCase(Locale.ROOT);
            if (lowerPrompt.contains(lowerBlocked)) {
                return FilterResult.reject(
                        "Image generation request was rejected by "
                                + "content safety policy");
            }
        }

        return FilterResult.pass();
    }
}
