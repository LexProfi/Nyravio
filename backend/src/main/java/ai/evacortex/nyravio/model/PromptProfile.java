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
package ai.evacortex.nyravio.model;

/** Store stable identifiers only. Editing a preview detaches it from the profile. */
public enum PromptProfile {
    GENERAL("General Assistant", "Adapt to the task, audience and requested level of detail."),
    ENGINEERING("Software Engineering", "Start from the existing interfaces and constraints. Explain relevant trade-offs, give implementable changes and identify tests and failure modes."),
    RESEARCH("Research & Analysis", "Frame the question, assess source quality and distinguish observation from inference. Compare plausible explanations and identify what could change the conclusion."),
    WRITING("Writing & Editing", "Write for the intended reader and purpose. Preserve the author's voice, meaning and factual qualifications. Deliver the requested copy directly."),
    CREATIVE("Creative & Design", "Develop a coherent concept around the audience and medium. Use hierarchy, contrast, spacing and accessible interaction to support the intended experience.");

    private final String label;
    private final String text;

    PromptProfile(String label, String text) {
        this.label = label;
        this.text = text;
    }

    public record Preview(String id, String label, String text) {}

    public Preview preview() {
        return new Preview(name(), label, text);
    }

    public static String resolve(RegisteredModel model) {
        var profile = model.getPromptProfile();
        return profile == null ? model.getCustomSystemPrompt() : profile.text;
    }
}
