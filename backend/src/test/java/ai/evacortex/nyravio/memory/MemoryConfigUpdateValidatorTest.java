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
package ai.evacortex.nyravio.memory;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import ai.evacortex.nyravio.admin.AdminConfigValidationRegistry;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.JsonNode;

class MemoryConfigUpdateValidatorTest {

    private static final String KEY = "personal-memory";
    private final ObjectMapper mapper = new ObjectMapper();
    private MemoryConfigUpdateValidator validator;

    @BeforeEach
    void setUp() {
        AdminConfigValidationRegistry registry = mock(AdminConfigValidationRegistry.class);
        validator = new MemoryConfigUpdateValidator(registry);
    }

    @Test
    void acceptsValidConfig() {
        JsonNode node = mapper.valueToTree(java.util.Map.of(
                "memoryModuleEnabled", true,
                "autoInjectionEnabled", true,
                "toolExposureEnabled", true,
                "maxFactsPerUser", 500,
                "topKRetrieval", 10));
        assertThat(validator.validate(KEY, node)).isEmpty();
    }

    @Test
    void acceptsEmptyObject() {
        JsonNode node = mapper.valueToTree(java.util.Map.of());
        assertThat(validator.validate(KEY, node)).isEmpty();
    }

    @Test
    void rejectsNullValue() {
        assertThat(validator.validate(KEY, null)).isPresent()
                .hasValueSatisfying(msg -> assertThat(msg).contains("JSON object"));
    }

    @Test
    void rejectsMistypedBooleanField() {
        JsonNode node = mapper.valueToTree(java.util.Map.of(
                "memoryModuleEnabled", "true"));
        Optional<String> error = validator.validate(KEY, node);
        assertThat(error).isPresent()
                .hasValueSatisfying(msg -> assertThat(msg).contains("memoryModuleEnabled")
                        .contains("boolean"));
    }

    @Test
    void rejectsMistypedAutoInjectionField() {
        JsonNode node = mapper.valueToTree(java.util.Map.of(
                "autoInjectionEnabled", 1));
        Optional<String> error = validator.validate(KEY, node);
        assertThat(error).isPresent()
                .hasValueSatisfying(msg -> assertThat(msg).contains("autoInjectionEnabled"));
    }

    @Test
    void rejectsMistypedMaxFactsPerUser() {
        JsonNode node = mapper.valueToTree(java.util.Map.of(
                "maxFactsPerUser", "500"));
        Optional<String> error = validator.validate(KEY, node);
        assertThat(error).isPresent()
                .hasValueSatisfying(msg -> assertThat(msg).contains("maxFactsPerUser")
                        .contains("integer"));
    }

    @Test
    void rejectsNegativeMaxFactsPerUser() {
        JsonNode node = mapper.valueToTree(java.util.Map.of(
                "maxFactsPerUser", -1));
        Optional<String> error = validator.validate(KEY, node);
        assertThat(error).isPresent()
                .hasValueSatisfying(msg -> assertThat(msg).contains("maxFactsPerUser")
                        .contains("between"));
    }

    @Test
    void rejectsViolatedReplayProtectionInvariant() {
        // replayWindow(60) + tombstoneRetention(60) = 120 < identityValidity(200)
        JsonNode node = mapper.valueToTree(java.util.Map.of(
                "replayRetentionWindowSeconds", 60,
                "tombstoneRetentionPeriodSeconds", 60,
                "identityValidityPeriodSeconds", 200));
        Optional<String> error = validator.validate(KEY, node);
        assertThat(error).isPresent()
                .hasValueSatisfying(msg -> assertThat(msg).containsIgnoringCase("replay")
                        .containsIgnoringCase("invariant"));
    }

    @Test
    void acceptsValidReplayProtectionInvariant() {
        // replayWindow(200) + tombstoneRetention(200) = 400 >= identityValidity(300)
        JsonNode node = mapper.valueToTree(java.util.Map.of(
                "replayRetentionWindowSeconds", 200,
                "tombstoneRetentionPeriodSeconds", 200,
                "identityValidityPeriodSeconds", 300));
        assertThat(validator.validate(KEY, node)).isEmpty();
    }

    @Test
    void replayInvariantUsesDefaultsForMissingFields() {
        // Only identityValidity set high, others use defaults
        // defaults: replay=120, tombstone=300 => 420 >= 1000? No => error
        JsonNode node = mapper.valueToTree(java.util.Map.of(
                "identityValidityPeriodSeconds", 1000));
        Optional<String> error = validator.validate(KEY, node);
        assertThat(error).isPresent()
                .hasValueSatisfying(msg -> assertThat(msg).containsIgnoringCase("replay"));
    }

    @Test
    void rejectsMistypedStringField() {
        JsonNode node = mapper.valueToTree(java.util.Map.of(
                "memoryToolInstruction", 42));
        Optional<String> error = validator.validate(KEY, node);
        assertThat(error).isPresent()
                .hasValueSatisfying(msg -> assertThat(msg)
                        .contains("memoryToolInstruction").contains("string"));
    }

    @Test
    void rejectsBlankRequiredStringField() {
        JsonNode node = mapper.valueToTree(java.util.Map.of(
                "memoryToolInstruction", ""));
        Optional<String> error = validator.validate(KEY, node);
        assertThat(error).isPresent()
                .hasValueSatisfying(msg -> assertThat(msg)
                        .contains("memoryToolInstruction").contains("blank"));
    }

    @Test
    void acceptsBlankTrailingLine() {
        JsonNode node = mapper.valueToTree(java.util.Map.of(
                "userProfileTrailingLine", ""));
        assertThat(validator.validate(KEY, node)).isEmpty();
    }

    @Test
    void rejectsMistypedTrailingLine() {
        JsonNode node = mapper.valueToTree(java.util.Map.of(
                "userProfileTrailingLine", 123));
        Optional<String> error = validator.validate(KEY, node);
        assertThat(error).isPresent()
                .hasValueSatisfying(msg -> assertThat(msg)
                        .contains("userProfileTrailingLine").contains("string"));
    }

    @Test
    void acceptsValidStringFields() {
        JsonNode node = mapper.valueToTree(java.util.Map.of(
                "memoryToolInstruction", "Custom instruction",
                "userProfileOpeningLine", "User profile:",
                "userProfileTrailingLine", ""));
        assertThat(validator.validate(KEY, node)).isEmpty();
    }
}
