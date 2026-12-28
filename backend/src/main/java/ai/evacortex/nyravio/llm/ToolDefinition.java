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

public record ToolDefinition(
        String name,
        String description,
        String parametersSchema
) {
    public ToolDefinition {
        if (parametersSchema == null) parametersSchema = "{\"type\":\"object\"}";
    }

    tools.jackson.databind.node.ObjectNode parameters() {
        var schema = SchemaDocument.parse(parametersSchema);
        if (schema.has("type") && !"object".equals(schema.get("type").asString(""))) {
            throw new IllegalArgumentException("Tool parameters must be an object schema");
        }
        return schema;
    }
}
