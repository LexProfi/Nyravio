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

import io.micrometer.core.instrument.MeterRegistry;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicInteger;
import org.springframework.boot.micrometer.metrics.autoconfigure.MeterRegistryCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
public class MetricsConfig {

    private final AtomicInteger inFlightRequests = new AtomicInteger(0);
    private final ObservabilityProperties observabilityProperties;

    public MetricsConfig(ObservabilityProperties observabilityProperties) {
        this.observabilityProperties = observabilityProperties;
    }

    @Bean
    public MeterRegistryCustomizer<MeterRegistry> metricsCommonTags() {
        String instance = System.getenv("HOSTNAME");
        if (instance == null || instance.isBlank()) {
            instance = "unknown";
        }
        String instanceId = instance.toLowerCase(Locale.ROOT);
        String environment = observabilityProperties.environment().toLowerCase(Locale.ROOT);
        String inFlightMetric = observabilityProperties.metricPrefix() + ".requests.in.flight";

        return registry -> {
            registry.config().commonTags(
                    "application", "nyravio",
                    "instance", instanceId,
                    "environment", environment);
            registry.gauge(inFlightMetric, inFlightRequests);
        };
    }

    public AtomicInteger inFlightRequests() {
        return inFlightRequests;
    }

    public String metricPrefix() {
        return observabilityProperties.metricPrefix();
    }
}
