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

import java.util.List;

/** Sources own storage and version selection. Only platform resources may supply policy. */
public interface SkillSource {
    record Scope(String tenant, String user, String project, String conversation) {}
    record Skill(String name, String title, String description, int version,
                 String compact, String instructions) {}

    List<Skill> available(Scope scope);
}
