/* Nyravio — Open-Source AI Workspace. SPDX-License-Identifier: Apache-2.0 */
package ai.evacortex.nyravio.toolserver;

import static org.assertj.core.api.Assertions.*;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

class McpHeaderPolicyTest {
    private final ObjectMapper json = new ObjectMapper();

    @Test
    void mirrorsNestedBooleanAndStringParametersByExactSchemaPaths() {
        var schema = json.createObjectNode().put("type", "object");
        var props = schema.putObject("properties");
        props.putObject("region").put("type", "string")
                .put("x-mcp-header", "Region");
        var nested = props.putObject("selection").put("type", "object");
        nested.putObject("properties").putObject("enabled")
                .put("type", "boolean").put("x-mcp-header", "Enabled");

        var args = json.createObjectNode();
        args.put("region", "eu-west-1");
        args.putObject("selection").put("enabled", true);
        var mappings = McpHeaderPolicy.mappings(schema);
        assertThat(mappings).hasSize(2);
        assertThat(McpHeaderPolicy.headers(mappings, args))
                .containsEntry("Mcp-Param-Region", "eu-west-1")
                .containsEntry("Mcp-Param-Enabled", "true");

        args.path("selection");
        assertThat(McpHeaderPolicy.headers(mappings, json.createObjectNode()))
                .isEmpty();
    }

    @Test
    void rejectsInvalidAndConflictingExtensionNames() {
        var schema = json.createObjectNode().put("type", "object");
        var props = schema.putObject("properties");
        props.putObject("a").put("type", "string")
                .put("x-mcp-header", "Region");
        props.putObject("b").put("type", "integer")
                .put("x-mcp-header", "region");
        assertThat(McpHeaderPolicy.mappings(schema)).isNull();

        var malformed = json.createObjectNode().put("type", "object");
        malformed.putObject("properties").putObject("a")
                .put("type", "number")
                .put("x-mcp-header", "Region");
        assertThat(McpHeaderPolicy.mappings(malformed)).isNull();

        malformed = json.createObjectNode().put("type", "object");
        malformed.putObject("properties").putObject("a")
                .put("type", "string")
                .put("x-mcp-header", "Bad:Header");
        assertThat(McpHeaderPolicy.mappings(malformed)).isNull();
    }

    @Test
    void nullablePrimitiveAnnotationIsSupportedAndNullValueOmitted() {
        var schema = json.createObjectNode().put("type", "object");
        schema.putObject("properties").putObject("region")
                .putArray("type").add("string").add("null");
        var property = (tools.jackson.databind.node.ObjectNode)
                schema.path("properties").path("region");
        property.put("x-mcp-header", "Region");
        var mappings = McpHeaderPolicy.mappings(schema);
        assertThat(mappings).hasSize(1);
        var args = json.createObjectNode();
        args.putNull("region");
        assertThat(McpHeaderPolicy.headers(mappings, args)).isEmpty();
        args.put("region", "eu-central");
        assertThat(McpHeaderPolicy.headers(mappings, args))
                .containsEntry("Mcp-Param-Region", "eu-central");
    }

    @Test
    void compositionAndArrayAnnotationsAreNeverStaticPaths() {
        var schema = json.createObjectNode().put("type", "object");
        schema.putObject("properties").putObject("ids")
                .put("type", "array")
                .putObject("items").put("type", "integer")
                .put("x-mcp-header", "Id");
        assertThat(McpHeaderPolicy.mappings(schema)).isNull();

        var conditional = json.createObjectNode().put("type", "object");
        conditional.putArray("oneOf").addObject()
                .putObject("properties").putObject("s")
                .put("type", "string").put("x-mcp-header", "S");
        assertThat(McpHeaderPolicy.mappings(conditional)).isNull();
    }

    @Test
    void encodesNonAsciiPaddingControlsAndSentinelButLeavesSafeAscii() {
        assertThat(McpHeaderPolicy.encode("us-west1")).isEqualTo("us-west1");
        assertThat(McpHeaderPolicy.encode(" padded "))
                .isEqualTo(encoded(" padded "));
        assertThat(McpHeaderPolicy.encode("Hello, 世界"))
                .isEqualTo(encoded("Hello, 世界"));
        assertThat(McpHeaderPolicy.encode("line1\nline2"))
                .isEqualTo(encoded("line1\nline2"));
        assertThat(McpHeaderPolicy.encode("=?base64?literal?="))
                .isEqualTo(encoded("=?base64?literal?="));
    }

    @Test
    void partialBase64SentinelIsNotDoubleEncoded() {
        assertThat(McpHeaderPolicy.encode("=?base64?payload-no-close"))
                .isEqualTo("=?base64?payload-no-close");
        assertThat(McpHeaderPolicy.encode("no-start?="))
                .isEqualTo("no-start?=");
        assertThat(McpHeaderPolicy.encode("=?base64?complete?="))
                .isEqualTo(encoded("=?base64?complete?="));
    }

    @Test
    void integerHeaderRejectsUnsafeRangeAndTypeMismatch() {
        var schema = json.createObjectNode().put("type", "object");
        schema.putObject("properties").putObject("id")
                .put("type", "integer").put("x-mcp-header", "AccountId");
        var mappings = McpHeaderPolicy.mappings(schema);
        var args = json.createObjectNode().put("id", 42);
        assertThat(McpHeaderPolicy.headers(mappings, args))
                .containsEntry("Mcp-Param-AccountId", "42");
        args.put("id", 9_007_199_254_740_992L);
        assertThatThrownBy(() -> McpHeaderPolicy.headers(mappings, args))
                .isInstanceOf(IllegalArgumentException.class);
        args.put("id", "not-an-integer");
        assertThatThrownBy(() -> McpHeaderPolicy.headers(mappings, args))
                .isInstanceOf(IllegalArgumentException.class);
    }

    private static String encoded(String value) {
        return "=?base64?" + Base64.getEncoder().encodeToString(
                value.getBytes(StandardCharsets.UTF_8)) + "?=";
    }
}
