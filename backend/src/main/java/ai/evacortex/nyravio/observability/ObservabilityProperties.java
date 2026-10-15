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

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "nyravio.observability")
public record ObservabilityProperties(
        String metricPrefix,
        double traceSampleRate,
        String traceExportUrl,
        int tenantMetricCardinalityThreshold,
        String environment) {

    static final String DEFAULT_PREFIX = "nyravio";
    static final double DEFAULT_TRACE_SAMPLE_RATE = 0.1;
    static final int DEFAULT_CARDINALITY_THRESHOLD = 100;
    static final String DEFAULT_ENVIRONMENT = "production";

    public ObservabilityProperties {
        if (metricPrefix == null || metricPrefix.isBlank()) {
            metricPrefix = DEFAULT_PREFIX;
        }
        if (traceSampleRate < 0.0 || traceSampleRate > 1.0) {
            traceSampleRate = DEFAULT_TRACE_SAMPLE_RATE;
        }
        if (tenantMetricCardinalityThreshold <= 0) {
            tenantMetricCardinalityThreshold = DEFAULT_CARDINALITY_THRESHOLD;
        }
        if (environment == null || environment.isBlank()) {
            environment = DEFAULT_ENVIRONMENT;
        }
    }
}
