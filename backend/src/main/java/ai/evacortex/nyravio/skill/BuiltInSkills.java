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
package ai.evacortex.nyravio.skill;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

@Component
final class BuiltInSkills implements SkillSource {
    private final List<Skill> skills;
    final String canvas;
    final String discovery;
    final String formats;

    BuiltInSkills() throws IOException {
        canvas = resource("canvas.txt");
        discovery = resource("discovery.txt");
        formats = resource("formats.txt");
        var entries = new ArrayList<Skill>();
        for (String name : List.of("artifact-authoring", "frontend-design", "document-authoring",
                "data-visualization", "spreadsheet-authoring", "visual-design", "code-authoring")) {
            String[] lines = resource(name + "/SKILL.md").split("\n", 7);
            if (lines.length != 7 || !"---".equals(lines[0]) || !"---".equals(lines[5])
                    || !name.equals(value(lines[1], "name"))) {
                throw new IllegalStateException("Invalid built-in skill: " + name);
            }
            String[] body = lines[6].split("\n\n", 2);
            int version = Integer.parseInt(value(lines[4], "version"));
            if (body.length != 2 || body[0].isBlank() || body[1].isBlank()
                    || lines[6].length() > 4096 || version < 1) {
                throw new IllegalStateException("Invalid skill body: " + name);
            }
            entries.add(new Skill(name, value(lines[2], "title"), value(lines[3], "description"),
                    version, body[0], body[1]));
        }
        skills = List.copyOf(entries);
    }

    private static String value(String line, String key) {
        String prefix = key + ": ";
        if (!line.startsWith(prefix) || line.substring(prefix.length()).isBlank()) {
            throw new IllegalStateException("Missing skill field: " + key);
        }
        return line.substring(prefix.length());
    }

    private static String resource(String path) throws IOException {
        String text = new ClassPathResource("skills/" + path)
                .getContentAsString(StandardCharsets.UTF_8).replace("\r\n", "\n").strip();
        if (text.isBlank()) throw new IllegalStateException("Empty instruction resource: " + path);
        return text;
    }

    @Override
    public List<Skill> available(Scope scope) {
        return skills;
    }
}
