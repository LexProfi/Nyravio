/*
 * Nyravio — Open-Source AI Workspace
 * SPDX-License-Identifier: Apache-2.0
 */
package ai.evacortex.nyravio.toolserver;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import tools.jackson.databind.JsonNode;

/**
 * MCP 2026-07-28 x-mcp-header support. Schemas are untrusted:
 * annotations under $ref, combinators and arrays are rejected, as are
 * non-primitive / duplicated / malformed header names.
 */
final class McpHeaderPolicy {
    record Mapping(String headerName, List<String> argumentPath, String type) {}

    private static final int MAX_HEADERS = 32;
    private static final int MAX_HEADER_BYTES = 4096;
    private static final BigDecimal MAX_SAFE_INTEGER =
            new BigDecimal("9007199254740991");

    private McpHeaderPolicy() {}

    /** Null means an invalid extension; empty list means no annotations. */
    static List<Mapping> mappings(JsonNode schema) {
        if (schema == null || !schema.isObject()) return null;
        List<Mapping> found = new ArrayList<>();
        Set<String> names = new HashSet<>();
        try {
            scan(schema, true, List.of(), found, names);
            return List.copyOf(found);
        } catch (IllegalArgumentException invalidSchema) {
            return null;
        }
    }

    private static void scan(JsonNode node, boolean reachable, List<String> path,
                             List<Mapping> found, Set<String> names) {
        if (node == null) return;
        if (node.isArray()) {
            for (JsonNode child : node) {
                scan(child, false, path, found, names);
            }
            return;
        }
        if (!node.isObject()) return;

        JsonNode annotation = node.get("x-mcp-header");
        if (annotation != null) {
            String header = annotation.isString() ? annotation.asString("") : "";
            String type = annotatedType(node.path("type"));
            if (!reachable || path.isEmpty() || !validToken(header)
                    || !Set.of("string", "integer", "boolean").contains(type)
                    || !names.add(header.toLowerCase(Locale.ROOT))
                    || found.size() >= MAX_HEADERS) {
                throw new IllegalArgumentException("Invalid x-mcp-header annotation");
            }
            found.add(new Mapping("Mcp-Param-" + header, List.copyOf(path), type));
        }

        for (var entry : node.properties()) {
            if ("x-mcp-header".equals(entry.getKey())) continue;
            if ("properties".equals(entry.getKey()) && reachable
                    && entry.getValue().isObject()) {
                for (var property : entry.getValue().properties()) {
                    List<String> childPath = new ArrayList<>(path);
                    childPath.add(property.getKey());
                    scan(property.getValue(), true, childPath, found, names);
                }
            } else {
                // All other schema paths, including compositions, refs and
                // array items, are not statically reachable for header use.
                scan(entry.getValue(), false, path, found, names);
            }
        }
    }

    /**
     * Nullable primitive types (e.g. ["string", "null"]) are allowed
     * by modern MCP. All other unions are ambiguous for HTTP mirroring.
     */
    private static String annotatedType(JsonNode typeNode) {
        if (typeNode.isString()) return typeNode.asString("");
        if (!typeNode.isArray() || typeNode.size() != 2) return "";
        String first = typeNode.get(0).asString("");
        String second = typeNode.get(1).asString("");
        if ("null".equals(first)) return second;
        if ("null".equals(second)) return first;
        return "";
    }

    private static boolean validToken(String name) {
        if (name == null || name.isEmpty() || name.length() > 128) return false;
        final String punctuation = "!#$%&'*+-.^_|~";
        for (int i = 0; i < name.length(); i++) {
            char c = name.charAt(i);
            if (!(c >= 'A' && c <= 'Z' || c >= 'a' && c <= 'z'
                    || c >= '0' && c <= '9'
                    || punctuation.indexOf(c) >= 0 || c == 96)) {
                return false;
            }
        }
        return true;
    }

    static Map<String, String> headers(List<Mapping> mappings, JsonNode args) {
        if (mappings == null || mappings.isEmpty()) return Map.of();
        Map<String, String> headers = new HashMap<>();
        for (Mapping mapping : mappings) {
            JsonNode node = args;
            for (String part : mapping.argumentPath()) {
                if (node == null || !node.isObject()) {
                    node = null;
                    break;
                }
                node = node.get(part);
            }
            if (node == null || node.isNull()) continue;
            String value;
            switch (mapping.type()) {
                case "string" -> {
                    if (!node.isString()) {
                        throw new IllegalArgumentException(
                                "MCP mirrored argument type mismatch");
                    }
                    value = node.asString();
                }
                case "integer" -> {
                    if (!node.isIntegralNumber()) {
                        throw new IllegalArgumentException(
                                "MCP mirrored argument must be integer");
                    }
                    BigDecimal number = new BigDecimal(node.toString());
                    if (number.abs().compareTo(MAX_SAFE_INTEGER) > 0) {
                        throw new IllegalArgumentException(
                                "MCP mirrored integer exceeds safe IEEE754 range");
                    }
                    value = number.toBigIntegerExact().toString();
                }
                case "boolean" -> {
                    if (!node.isBoolean()) {
                        throw new IllegalArgumentException(
                                "MCP mirrored argument must be boolean");
                    }
                    value = Boolean.toString(node.asBoolean());
                }
                default -> throw new IllegalArgumentException(
                        "Invalid mirrored MCP argument schema");
            }
            headers.put(mapping.headerName(), encode(value));
        }
        return Map.copyOf(headers);
    }

    static String encode(String value) {
        if (value == null) throw new IllegalArgumentException("Missing header value");
        byte[] bytes = value.getBytes(StandardCharsets.UTF_8);
        if (bytes.length > MAX_HEADER_BYTES) {
            throw new IllegalArgumentException("MCP mirrored header too large");
        }
        boolean asciiSafe = !(value.startsWith("=?base64?")
                && value.endsWith("?="));
        if (!value.isEmpty() && (value.charAt(0) == ' '
                || value.charAt(0) == '\t'
                || value.charAt(value.length() - 1) == ' '
                || value.charAt(value.length() - 1) == '\t')) {
            asciiSafe = false;
        }
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c != '\t' && (c < 0x20 || c > 0x7e)) {
                asciiSafe = false;
            }
        }
        if (asciiSafe) return value;
        return "=?base64?" + Base64.getEncoder().encodeToString(bytes) + "?=";
    }
}
