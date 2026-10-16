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

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class ContextEngineConfiguration {

    @Bean
    public TelemetryRingBuffer telemetryRingBuffer(
            ContextEngineProperties properties) {
        return new TelemetryRingBuffer(
                properties.telemetryMaxRecords(),
                properties.telemetryMaxAgeSeconds() * 1000L);
    }

    @Bean
    public BudgetPlanner budgetPlanner(
            ContextEngineProperties properties) {
        return new BudgetPlanner(properties);
    }
}
