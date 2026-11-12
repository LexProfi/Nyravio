/*
 * Nyravio — Open-Source AI Workspace
 * SPDX-License-Identifier: Apache-2.0
 */
package ai.evacortex.nyravio.toolserver;

import tools.jackson.databind.JsonNode;

/**
 * Conservative structural limits for untrusted MCP tool input schemas.
 * A tool is hidden from the LLM if its schema is malformed or too complex.
 * JSON Schema semantics remain the provider's responsibility.
 */
final class McpSchemaPolicy {
    private static final int MAX_DEPTH = 32;
    private static final int MAX_NODES = 1024;
    private static final int MAX_STRING_CHARS = 8192;

    private McpSchemaPolicy() {}

    static boolean acceptable(JsonNode schema) {
        if (schema == null || !schema.isObject()) return false;
        JsonNode type = schema.get("type");
        if (type != null && !"object".equals(type.asString(""))) return false;
        JsonNode properties = schema.get("properties");
        if (properties != null && !properties.isObject()) return false;
        JsonNode required = schema.get("required");
        if (required != null && !required.isArray()) return false;
        if (required != null) {
            for (JsonNode item : required) {
                if (!item.isString() || item.asString().length() > 128) return false;
            }
        }
        int[] visited = {0};
        return belowLimits(schema, 0, visited)
                && McpHeaderPolicy.mappings(schema) != null;
    }

    private static boolean belowLimits(JsonNode node, int depth, int[] visited) {
        if (depth > MAX_DEPTH || ++visited[0] > MAX_NODES) return false;
        if (node.isString() && node.asString().length() > MAX_STRING_CHARS) {
            return false;
        }
        if (node.isObject()) {
            for (var entry : node.properties()) {
                if (entry.getKey().length() > 256
                        || !belowLimits(entry.getValue(), depth + 1, visited)) {
                    return false;
                }
            }
        } else if (node.isArray()) {
            for (JsonNode child : node) {
                if (!belowLimits(child, depth + 1, visited)) return false;
            }
        }
        return true;
    }
}
