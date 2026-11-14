/*
 * Nyravio — Open-Source AI Workspace
 *
 * Copyright (c) 2026 Aleksandr Listopad.
 * Developed by EvaCortex Lab.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at:
 *
 *     https://www.apache.org/licenses/LICENSE-2.0
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package ai.evacortex.nyravio.admin;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Optional;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

class AdminConfigValidationRegistryTest {

    private final ObjectMapper mapper = new ObjectMapper();

    @Test
    void validateReturnsEmptyWhenNoValidatorsRegistered() {
        AdminConfigValidationRegistry registry = new AdminConfigValidationRegistry();
        ObjectNode value = mapper.createObjectNode().put("key", "value");

        Optional<String> result = registry.validate("some.config", value);

        assertThat(result).isEmpty();
    }

    @Test
    void validateReturnsErrorWhenValidatorFails() {
        AdminConfigValidationRegistry registry = new AdminConfigValidationRegistry();
        registry.register("test.config", (key, value) ->
                Optional.of("Field 'required' is missing"));

        ObjectNode value = mapper.createObjectNode();
        Optional<String> result = registry.validate("test.config", value);

        assertThat(result).isPresent().hasValue("Field 'required' is missing");
    }

    @Test
    void validateReturnsEmptyWhenValidatorPasses() {
        AdminConfigValidationRegistry registry = new AdminConfigValidationRegistry();
        registry.register("test.config", (key, value) -> Optional.empty());

        ObjectNode value = mapper.createObjectNode().put("ok", true);
        Optional<String> result = registry.validate("test.config", value);

        assertThat(result).isEmpty();
    }

    @Test
    void validateRunsMultipleValidators() {
        AdminConfigValidationRegistry registry = new AdminConfigValidationRegistry();
        registry.register("test.config", (key, value) -> Optional.empty());
        registry.register("test.config", (key, value) ->
                Optional.of("Second validator failed"));

        ObjectNode value = mapper.createObjectNode();
        Optional<String> result = registry.validate("test.config", value);

        assertThat(result).isPresent().hasValue("Second validator failed");
    }

    @Test
    void validateStopsAtFirstError() {
        AdminConfigValidationRegistry registry = new AdminConfigValidationRegistry();
        registry.register("test.config", (key, value) ->
                Optional.of("First error"));
        registry.register("test.config", (key, value) ->
                Optional.of("Second error"));

        ObjectNode value = mapper.createObjectNode();
        Optional<String> result = registry.validate("test.config", value);

        assertThat(result).isPresent().hasValue("First error");
    }

    @Test
    void validateDifferentKeysAreIndependent() {
        AdminConfigValidationRegistry registry = new AdminConfigValidationRegistry();
        registry.register("key.a", (key, value) -> Optional.of("Fail A"));

        ObjectNode value = mapper.createObjectNode();
        assertThat(registry.validate("key.a", value)).isPresent();
        assertThat(registry.validate("key.b", value)).isEmpty();
    }

    @Test
    void hasValidatorsReturnsTrueWhenRegistered() {
        AdminConfigValidationRegistry registry = new AdminConfigValidationRegistry();
        registry.register("test.config", (key, value) -> Optional.empty());

        assertThat(registry.hasValidators("test.config")).isTrue();
        assertThat(registry.hasValidators("other.config")).isFalse();
    }
}
