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
    GENERAL("General Assistant"),
    ENGINEERING("Software Engineering"),
    RESEARCH("Research & Analysis"),
    WRITING("Writing & Editing"),
    CREATIVE("Creative & Design");

    private final String label;
    private final String text;

    PromptProfile(String label) {
        this.label = label;
        String path = "/prompts/profiles/" + name().toLowerCase(java.util.Locale.ROOT) + ".txt";
        try (var stream = PromptProfile.class.getResourceAsStream(path)) {
            if (stream == null) throw new IllegalStateException("Missing profile " + path);
            text = new String(stream.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8).strip();
            if (text.isEmpty()) throw new IllegalStateException("Empty profile " + path);
        } catch (java.io.IOException error) {
            throw new java.io.UncheckedIOException(error);
        }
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
