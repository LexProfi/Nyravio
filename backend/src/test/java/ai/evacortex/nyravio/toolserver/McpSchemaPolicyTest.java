/*
 * Nyravio — Open-Source AI Workspace
 * SPDX-License-Identifier: Apache-2.0
 */
package ai.evacortex.nyravio.toolserver;

import static org.assertj.core.api.Assertions.assertThat;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

class McpSchemaPolicyTest {
    private final ObjectMapper json = new ObjectMapper();

    @Test
    void rejectsMissingAndInvalidSchemas() {
        assertThat(McpSchemaPolicy.acceptable(null)).isFalse();
        assertThat(McpSchemaPolicy.acceptable(json.valueToTree("not a schema")))
                .isFalse();
        ObjectNode invalidType = json.createObjectNode().put("type", "array");
        assertThat(McpSchemaPolicy.acceptable(invalidType)).isFalse();
        ObjectNode invalidRequired = json.createObjectNode();
        invalidRequired.put("type", "object");
        invalidRequired.put("required", "all");
        assertThat(McpSchemaPolicy.acceptable(invalidRequired)).isFalse();
    }

    @Test
    void acceptsOrdinaryObjectArgumentsAndNestedDefinitions() {
        ObjectNode root = json.createObjectNode().put("type", "object");
        ObjectNode props = root.putObject("properties");
        props.putObject("target").put("type", "string");
        props.putObject("count").put("type", "integer");
        root.putArray("required").add("target");
        assertThat(McpSchemaPolicy.acceptable(root)).isTrue();
    }

    @Test
    void rejectsDeeplyNestedOrExtremelyWideSchemas() {
        ObjectNode deep = json.createObjectNode();
        ObjectNode cursor = deep;
        for (int i = 0; i < 40; i++) {
            cursor = cursor.putObject("nested");
        }
        assertThat(McpSchemaPolicy.acceptable(deep)).isFalse();

        ObjectNode wide = json.createObjectNode();
        var entries = wide.putArray("definitions");
        for (int i = 0; i < 1100; i++) {
            entries.addObject().put("name", "property-" + i);
        }
        assertThat(McpSchemaPolicy.acceptable(wide)).isFalse();
    }

    @Test
    void refusesMassiveDescriptionsAndInvalidRequiredMembers() {
        ObjectNode oversized = json.createObjectNode().put("type", "object");
        oversized.put("description", "x".repeat(8193));
        assertThat(McpSchemaPolicy.acceptable(oversized)).isFalse();
        ObjectNode badRequired = json.createObjectNode();
        badRequired.putArray("required").add(15);
        assertThat(McpSchemaPolicy.acceptable(badRequired)).isFalse();
    }
}
