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
package ai.evacortex.nyravio.observability;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class EndpointGroupTest {

    @Test
    void classifyAuthPaths() {
        assertThat(EndpointGroup.classify("/api/auth/login")).isEqualTo(EndpointGroup.AUTH);
        assertThat(EndpointGroup.classify("/api/auth/refresh")).isEqualTo(EndpointGroup.AUTH);
        assertThat(EndpointGroup.classify("/api/auth/mfa/verify")).isEqualTo(EndpointGroup.AUTH);
        assertThat(EndpointGroup.classify("/api/auth/sso/providers")).isEqualTo(EndpointGroup.AUTH);
        assertThat(EndpointGroup.classify("/api/auth")).isEqualTo(EndpointGroup.AUTH);
        assertThat(EndpointGroup.classify("/api/setup")).isEqualTo(EndpointGroup.AUTH);
    }

    @Test
    void classifyAdminPaths() {
        assertThat(EndpointGroup.classify("/api/admin/config")).isEqualTo(EndpointGroup.ADMIN);
        assertThat(EndpointGroup.classify("/api/admin/users/123/unlock")).isEqualTo(EndpointGroup.ADMIN);
        assertThat(EndpointGroup.classify("/api/groups")).isEqualTo(EndpointGroup.ADMIN);
        assertThat(EndpointGroup.classify("/api/groups/123/members")).isEqualTo(EndpointGroup.ADMIN);
        assertThat(EndpointGroup.classify("/api/permissions")).isEqualTo(EndpointGroup.ADMIN);
        assertThat(EndpointGroup.classify("/api/permissions/grants")).isEqualTo(EndpointGroup.ADMIN);
        assertThat(EndpointGroup.classify("/api/permissions/effective/me")).isEqualTo(EndpointGroup.ADMIN);
    }

    @Test
    void classifyChatPaths() {
        assertThat(EndpointGroup.classify("/api/chat")).isEqualTo(EndpointGroup.CHAT);
        assertThat(EndpointGroup.classify("/api/chat/123")).isEqualTo(EndpointGroup.CHAT);
        assertThat(EndpointGroup.classify("/api/conversations")).isEqualTo(EndpointGroup.CHAT);
        assertThat(EndpointGroup.classify("/api/conversations/456/messages")).isEqualTo(EndpointGroup.CHAT);
    }

    @Test
    void classifyRetrievalPaths() {
        assertThat(EndpointGroup.classify("/api/retrieval/search")).isEqualTo(EndpointGroup.RETRIEVAL);
        assertThat(EndpointGroup.classify("/api/retrieval")).isEqualTo(EndpointGroup.RETRIEVAL);
        assertThat(EndpointGroup.classify("/api/search")).isEqualTo(EndpointGroup.RETRIEVAL);
        assertThat(EndpointGroup.classify("/api/search/hybrid")).isEqualTo(EndpointGroup.RETRIEVAL);
    }

    @Test
    void classifyHealthPaths() {
        assertThat(EndpointGroup.classify("/actuator/health")).isEqualTo(EndpointGroup.HEALTH);
        assertThat(EndpointGroup.classify("/actuator/prometheus")).isEqualTo(EndpointGroup.HEALTH);
        assertThat(EndpointGroup.classify("/health/live")).isEqualTo(EndpointGroup.HEALTH);
        assertThat(EndpointGroup.classify("/health/ready")).isEqualTo(EndpointGroup.HEALTH);
    }

    @Test
    void classifyUnknownAsOther() {
        assertThat(EndpointGroup.classify("/api/unknown")).isEqualTo(EndpointGroup.OTHER);
        assertThat(EndpointGroup.classify("/random/path")).isEqualTo(EndpointGroup.OTHER);
        assertThat(EndpointGroup.classify("")).isEqualTo(EndpointGroup.OTHER);
        assertThat(EndpointGroup.classify(null)).isEqualTo(EndpointGroup.OTHER);
    }

    @Test
    void classifyCaseInsensitive() {
        assertThat(EndpointGroup.classify("/API/AUTH/LOGIN")).isEqualTo(EndpointGroup.AUTH);
        assertThat(EndpointGroup.classify("/Health/Live")).isEqualTo(EndpointGroup.HEALTH);
        assertThat(EndpointGroup.classify("/API/ADMIN/CONFIG")).isEqualTo(EndpointGroup.ADMIN);
    }
}
