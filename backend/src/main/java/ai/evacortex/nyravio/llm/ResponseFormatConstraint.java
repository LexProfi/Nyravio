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
package ai.evacortex.nyravio.llm;

import ai.evacortex.nyravio.model.ModelCapability;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

/** A raw JSON Schema or a request for a single JSON object. */
public record ResponseFormatConstraint(
        ResponseFormatType type,
        String schema
) {
    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(ResponseFormatConstraint.class);

    static void apply(ChatCompletionRequest request, ProviderType provider, ObjectMapper mapper, ObjectNode root) {
        var format = request.responseFormat();
        if (format == null) return;
        var capability = switch (format.type()) {
            case JSON_OBJECT -> ModelCapability.STRUCTURED_OUTPUT_JSON;
            case JSON_SCHEMA -> ModelCapability.STRUCTURED_OUTPUT_SCHEMA;
        };
        if (!request.capabilities().contains(capability)
                || provider == ProviderType.ANTHROPIC && format.type() == ResponseFormatType.JSON_OBJECT) {
            log.warn("No native {} constraint for this {} registration", format.type(), provider);
            return;
        }
        var schema = format.type() == ResponseFormatType.JSON_SCHEMA ? format.parseSchema(mapper) : null;
        switch (provider) {
            case LOCAL, OPENAI_COMPATIBLE -> {
                var field = root.putObject("response_format");
                if (schema == null) {
                    field.put("type", "json_object");
                } else {
                    field.put("type", "json_schema");
                    var spec = field.putObject("json_schema");
                    spec.put("name", "response");
                    spec.put("strict", true);
                    spec.set("schema", schema);
                }
            }
            case GOOGLE -> {
                var config = root.get("generationConfig") instanceof ObjectNode existing
                        ? existing : root.putObject("generationConfig");
                config.put("responseMimeType", "application/json");
                if (schema != null) config.set("responseJsonSchema", schema);
            }
            case ANTHROPIC -> {
                var field = root.putObject("output_config").putObject("format");
                field.put("type", "json_schema");
                field.set("schema", schema);
            }
        }
    }

    private ObjectNode parseSchema(ObjectMapper mapper) {
        if (schema != null && mapper.readTree(schema) instanceof ObjectNode object) return object;
        throw new IllegalArgumentException("Expected a JSON Schema object");
    }
}
