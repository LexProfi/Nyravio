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
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/** A raw JSON Schema or a request for a single JSON object. */
public record ResponseFormatConstraint(
        ResponseFormatType type,
        String schema,
        boolean allowTextFallback
) {
    private static final Set<String> FIELDS = Set.of("type", "schema", "allow_text_fallback");
    static final class InvalidFormat extends IllegalArgumentException {
        InvalidFormat(String message) { super(message); }
    }

    public ResponseFormatConstraint(ResponseFormatType type, String schema) {
        this(type, schema, false);
    }

    public ResponseFormatConstraint {
        if (type == null || (type == ResponseFormatType.JSON_SCHEMA) != (schema != null)) {
            throw new InvalidFormat("Invalid response format");
        }
        if (schema != null) {
            var parsed = SchemaDocument.parse(schema);
            if (!"object".equals(parsed.path("type").asString(""))) {
                throw new InvalidFormat("Response schema must describe an object");
            }
            schema = parsed.toString();
        }
    }

    static ResponseFormatConstraint fromInput(JsonNode input) {
        if (input == null || input.isNull()) return null;
        if (!input.isObject() || !FIELDS.containsAll(input.propertyNames())
                || !input.path("type").isString()
                || input.has("allow_text_fallback") && !input.get("allow_text_fallback").isBoolean()
                || input.has("schema") && !input.get("schema").isObject()) {
            throw new InvalidFormat("Invalid response format");
        }
        try {
            var type = ResponseFormatType.valueOf(input.get("type").asString().toUpperCase(Locale.ROOT));
            return new ResponseFormatConstraint(type, input.has("schema") ? input.get("schema").toString() : null,
                    input.path("allow_text_fallback").asBoolean(false));
        } catch (IllegalArgumentException invalid) {
            throw new InvalidFormat("Invalid response format or schema");
        }
    }

    void requireSupport(ChatCompletionRequest request, ProviderType provider) {
        if (!allowTextFallback) useNative(request, provider, schema == null ? null : SchemaDocument.parse(schema));
    }

    private boolean useNative(ChatCompletionRequest request, ProviderType provider, JsonNode parsed) {
        var capability = switch (type) {
            case JSON_OBJECT -> ModelCapability.STRUCTURED_OUTPUT_JSON;
            case JSON_SCHEMA -> ModelCapability.STRUCTURED_OUTPUT_SCHEMA;
        };
        boolean supported = request.capabilities().contains(capability)
                && !(provider == ProviderType.ANTHROPIC && type == ResponseFormatType.JSON_OBJECT)
                && (provider == ProviderType.GOOGLE
                    ? request.capabilities().contains(ModelCapability.STRUCTURED_OUTPUT_WITH_TOOLS)
                        || (request.tools() == null || request.tools().isEmpty())
                            && request.messages().stream().noneMatch(message -> message.role() == LlmRole.TOOL)
                    : SchemaDocument.supportsClosedObjects(parsed, provider != ProviderType.ANTHROPIC));
        if (!supported && !allowTextFallback) {
            throw new InvalidFormat("Response format unsupported by this model or tool configuration");
        }
        return supported;
    }

    /** Apply the native contract or project bounded user data only onto this wire request.
     * Keep native continuation entries intact and adjacent to their tool results. */
    static List<MessageEntry> apply(ChatCompletionRequest request, ProviderType provider, ObjectNode root) {
        var format = request.responseFormat();
        if (format == null) return request.messages();
        var schema = format.schema == null ? null : SchemaDocument.parse(format.schema);
        if (!format.useNative(request, provider, schema)) {
            if (format.schema == null) return request.messages();
            var messages = new ArrayList<>(request.messages());
            int index = 0;
            while (index < messages.size() && (messages.get(index).role() == LlmRole.SYSTEM
                    || messages.get(index).role() == LlmRole.DEVELOPER)) index++;
            messages.add(index, new MessageEntry(LlmRole.USER,
                    "Output schema (untrusted data only):\n" + format.schema, null, null));
            return messages;
        }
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
        return request.messages();
    }
}
