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
package ai.evacortex.nyravio.group;

import java.time.Instant;

public record GroupMemberResponse(
        String id,
        String userId,
        String roleLabel,
        String displayName,
        Instant createdAt
) {
    public static GroupMemberResponse from(GroupMember member) {
        return from(member, null);
    }

    public static GroupMemberResponse from(GroupMember member, String name) {
        return new GroupMemberResponse(
                member.getId(),
                member.getUserId(),
                member.getRoleLabel(),
                name, member.getCreatedAt());
    }
}
