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

import java.util.ArrayList;
import java.util.List;

/** A static instruction decision. Never returns prompt text to the metadata endpoint. */
record InstructionPlan(boolean append, String conversation) {
    enum Source {
        PLATFORM("Platform", false), POLICY("Organization policy", false),
        ORGANIZATION("Organization instructions", true), MODEL("Model instructions", true),
        PERSONAL("Personal instructions", true), PROJECT("Project", true),
        CONVERSATION("Conversation", false);

        final String label;
        final boolean inherited;

        Source(String label, boolean inherited) {
            this.label = label;
            this.inherited = inherited;
        }
    }

    InstructionPlan {
        if (conversation != null && conversation.isBlank()) conversation = null;
    }

    boolean inherit() {
        return append || conversation == null;
    }

    boolean allows(Source source) {
        return !source.inherited || inherit();
    }

    String select(Source source, String value) {
        return allows(source) && value != null && !value.isBlank() ? value : null;
    }

    record Summary(String mode, List<String> active, List<String> excluded) {}

    Summary describe(String policy, String organization, String model, String profileLabel,
                     String personal, String project) {
        var active = new ArrayList<String>();
        var excluded = new ArrayList<String>();
        for (var source : Source.values()) {
            String label = source == Source.MODEL && profileLabel != null ? profileLabel : source.label;
            String configured = switch (source) {
                case PLATFORM -> SystemPromptProvider.PLATFORM_BASE_PROMPT;
                case POLICY -> policy;
                case ORGANIZATION -> organization;
                case MODEL -> model;
                case PERSONAL -> personal;
                case PROJECT -> project;
                case CONVERSATION -> conversation;
            };
            if (configured != null && !configured.isBlank()) {
                (allows(source) ? active : excluded).add(label);
            }
        }
        return new Summary(append ? "Append" : "Replace", List.copyOf(active), List.copyOf(excluded));
    }
}
