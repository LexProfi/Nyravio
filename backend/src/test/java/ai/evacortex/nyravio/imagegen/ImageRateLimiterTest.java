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

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

import ai.evacortex.nyravio.error.RateLimitException;
import java.sql.Timestamp;
import java.time.Instant;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

class ImageRateLimiterTest {
    @Test void usesRollingExpiryInsteadOfRestartingTheWindow() {
        var jdbc = mock(JdbcTemplate.class);
        var now = Instant.now();
        when(jdbc.queryForObject("select clock_timestamp()",Timestamp.class)).thenReturn(Timestamp.from(now));
        when(jdbc.queryForObject(startsWith("select max("),eq(Timestamp.class),any(Object[].class)))
                .thenReturn(Timestamp.from(now.minusSeconds(86390)));
        assertThatThrownBy(() -> new ImageRateLimiter(jdbc).reserve("t","u",1,ImageGenerationConfig.defaults()))
                .isInstanceOfSatisfying(RateLimitException.class,e->assertThat(e.retryAfterSeconds()).isBetween(10L,11L));
    }
}
