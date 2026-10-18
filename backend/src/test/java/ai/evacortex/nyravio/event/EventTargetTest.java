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
package ai.evacortex.nyravio.event;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

class EventTargetTest {

    @Nested
    class Broadcast {

        @Test
        void createsBroadcastTarget() {
            EventTarget target = EventTarget.broadcast();
            assertThat(target.scope()).isEqualTo(EventScope.TENANT_BROADCAST);
            assertThat(target.targetId()).isNull();
        }
    }

    @Nested
    class ForUser {

        @Test
        void createsUserTarget() {
            EventTarget target = EventTarget.forUser("user-1");
            assertThat(target.scope()).isEqualTo(EventScope.USER_TARGETED);
            assertThat(target.targetId()).isEqualTo("user-1");
        }

        @Test
        void rejectsNullUserId() {
            assertThatThrownBy(() -> EventTarget.forUser(null))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("userId");
        }

        @Test
        void rejectsBlankUserId() {
            assertThatThrownBy(() -> EventTarget.forUser("  "))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("userId");
        }
    }

    @Nested
    class ForProject {

        @Test
        void createsProjectTarget() {
            EventTarget target = EventTarget.forProject("proj-1");
            assertThat(target.scope()).isEqualTo(EventScope.PROJECT_TARGETED);
            assertThat(target.targetId()).isEqualTo("proj-1");
        }

        @Test
        void rejectsNullProjectId() {
            assertThatThrownBy(() -> EventTarget.forProject(null))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("projectId");
        }

        @Test
        void rejectsBlankProjectId() {
            assertThatThrownBy(() -> EventTarget.forProject("  "))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("projectId");
        }
    }
}
