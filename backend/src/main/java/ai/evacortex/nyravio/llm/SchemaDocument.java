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

import java.util.HashSet;
import java.util.Set;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/** Bounded structural checks shared by response and function schemas.
 * Dialect-specific keywords and value constraints remain provider checks. */
final class SchemaDocument {
    private static final int MAX_CHARS = 32768;
    private static final JsonMapper JSON = JsonMapper.builder()
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS,
                    DeserializationFeature.FAIL_ON_READING_DUP_TREE_KEY).build();
    private static final Set<String> TYPES = Set.of("object", "array", "string", "number", "integer", "boolean", "null");

    private static final Set<String> SCHEMA_MAPS = Set.of("properties", "patternProperties", "$defs", "definitions");
    private static final Set<String> SCHEMA_ARRAYS = Set.of("anyOf", "allOf", "oneOf", "prefixItems");

    private SchemaDocument() {}

    static ObjectNode parse(String raw) {
        require(raw != null && raw.length() <= MAX_CHARS);
        JsonNode root;
        try {
            root = JSON.readTree(raw);
        } catch (RuntimeException invalid) {
            throw new IllegalArgumentException("Malformed JSON schema");
        }
        require(root instanceof ObjectNode);
        checkSize(root, 0);
        checkSchema(root);
        return (ObjectNode) root;
    }

    private static void checkSize(JsonNode node, int depth) {
        require(depth <= 32);
        if (node.isContainer()) {
            for (var child : node) checkSize(child, depth + 1);
        }
    }

    private static void checkSchema(JsonNode schema) {
        require(schema.isObject());
        if (schema.has("description")) require(schema.get("description").isString());
        if (schema.has("title")) require(schema.get("title").isString());
        var type = schema.get("type");
        if (type != null) {
            if (type.isArray()) {
                require(!type.isEmpty());
                var types = new HashSet<String>();
                for (var item : type) require(TYPES.contains(item.asString("")) && types.add(item.asString()));
            } else {
                require(TYPES.contains(type.asString("")));
            }
        }
        for (String key : SCHEMA_MAPS) {
            var fields = schema.get(key);
            if (fields == null) continue;
            require(fields.isObject());
            for (var field : fields) checkSchema(field);
        }
        var required = schema.get("required");
        if (required != null) {
            require(required.isArray());
            var names = new HashSet<String>();
            for (var item : required) require(item.isString() && names.add(item.asString()));
        }
        for (String key : SCHEMA_ARRAYS) {
            var alternatives = schema.get(key);
            if (alternatives == null) continue;
            require(alternatives.isArray() && !alternatives.isEmpty());
            for (var item : alternatives) checkSchema(item);
        }
        if (schema.has("items")) checkSchema(schema.get("items"));
        var additional = schema.get("additionalProperties");
        if (additional != null && !additional.isBoolean()) checkSchema(additional);
        if (schema.has("enum")) require(schema.get("enum").isArray() && !schema.get("enum").isEmpty());
        if (schema.has("$ref")) require(schema.get("$ref").asString("").startsWith("#"));
    }

    /** Follow schema positions only. Examples, defaults and enum values are user data. */
    static boolean supportsClosedObjects(JsonNode schema, boolean requireEveryProperty) {
        if (schema == null) return true;
        var type = schema.path("type");
        boolean object = "object".equals(type.asString("")) || schema.has("properties");
        if (type.isArray()) {
            for (var member : type) object |= "object".equals(member.asString(""));
        }
        if (object) {
            var extra = schema.get("additionalProperties");
            if (extra == null || !extra.isBoolean() || extra.asBoolean()) return false;
            var fields = schema.path("properties").propertyNames();
            var required = schema.path("required");
            if (requireEveryProperty && fields.size() != required.size()) return false;
            for (var key : required) {
                if (!fields.contains(key.asString())) return false;
            }
        }
        for (var entry : schema.properties()) {
            if (SCHEMA_MAPS.contains(entry.getKey()) || SCHEMA_ARRAYS.contains(entry.getKey())) {
                for (var child : entry.getValue()) {
                    if (!supportsClosedObjects(child, requireEveryProperty)) return false;
                }
            }
        }
        return supportsClosedObjects(schema.get("items"), requireEveryProperty);
    }

    private static void require(boolean condition) {
        if (!condition) throw new IllegalArgumentException("Invalid or oversized JSON schema");
    }
}
