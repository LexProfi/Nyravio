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

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Optional;
import org.springframework.stereotype.Service;

@Service
public final class SkillRegistry {
    public enum Trust { PLATFORM, DATA }
    public record Entry(SkillSource.Skill skill, Trust trust) {}

    private final List<SkillSource> sources;

    public SkillRegistry(List<SkillSource> sources) {
        this.sources = List.copyOf(sources);
    }

    public List<Entry> available(SkillSource.Scope scope) {
        var entries = new LinkedHashMap<String, Entry>();
        for (SkillSource source : sources) {
            // Trust is assigned here, never read from a manifest or tool output.
            Trust trust = source instanceof BuiltInSkills ? Trust.PLATFORM : Trust.DATA;
            for (var skill : source.available(scope)) {
                if (entries.putIfAbsent(skill.name(), new Entry(skill, trust)) != null) {
                    throw new IllegalStateException("Ambiguous skill identifier");
                }
            }
        }
        return List.copyOf(entries.values());
    }

    public Optional<SkillSource.Skill> resolve(SkillSource.Scope scope, String name) {
        return available(scope).stream().filter(entry -> entry.trust() == Trust.PLATFORM)
                .map(Entry::skill).filter(skill -> skill.name().equals(name)).findFirst();
    }
}
