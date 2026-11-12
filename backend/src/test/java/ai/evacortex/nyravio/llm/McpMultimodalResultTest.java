/* Nyravio — Open-Source AI Workspace. SPDX-License-Identifier: Apache-2.0 */
package ai.evacortex.nyravio.llm;

import static org.assertj.core.api.Assertions.*;
import ai.evacortex.nyravio.toolserver.McpJsonRpc;
import java.util.List;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

class McpMultimodalResultTest {
    @Test
    void normalizedTextKeepsProvenanceButNotBase64Payload() {
        ObjectMapper mapper = new ObjectMapper();
        var image = mapper.createObjectNode();
        image.put("type", "image");
        image.put("mimeType", "image/png");
        image.put("data", "aW1hZ2VieXRlcw==");
        var resource = mapper.createObjectNode();
        resource.put("type", "resource_link");
        resource.put("uri", "https://example.org/resource/12");
        var structured = mapper.createObjectNode();
        structured.put("ok", true);
        var result = new McpJsonRpc.ToolCallResult(
                List.of(new McpJsonRpc.ToolCallContent("image", "", image),
                        new McpJsonRpc.ToolCallContent("resource_link", "", resource)),
                false, structured, "complete");

        String fallback = McpToolOutputLimiter.normalize(result);
        assertThat(fallback).contains("MIME=image/png",
                "URI reference available", "\"ok\":true");
        assertThat(fallback).doesNotContain("https://example.org/resource/12");
        assertThat(fallback).doesNotContain("aW1hZ2VieXRlcw==");
        assertThat(McpToolOutputLimiter.boundedRich(result))
                .isSameAs(result);
    }

    @Test
    void signedResourceUrlNeverEntersTextOnlyModelFallback() {
        ObjectMapper mapper = new ObjectMapper();
        var link = mapper.createObjectNode();
        link.put("type", "resource_link");
        link.put("uri", "https://example.org/report?access_token=private-secret#fragment");
        var result = new McpJsonRpc.ToolCallResult(
                List.of(new McpJsonRpc.ToolCallContent(
                        "resource_link", "", link)), false);

        String text = McpToolOutputLimiter.normalize(result);

        assertThat(text).contains("URI reference available");
        assertThat(text).doesNotContain(
                "private-secret", "access_token", "#fragment",
                "https://example.org/report");
    }

    @Test
    void truncatedFallbackIncludingNoticeNeverExceedsHardLimit() {
        var blocks = List.of(new McpJsonRpc.ToolCallContent(
                "text", "A".repeat(McpToolOutputLimiter.MAX_RESULT_CHARS + 100)));
        String output = McpToolOutputLimiter.join(blocks);
        assertThat(output.length()).isLessThanOrEqualTo(
                McpToolOutputLimiter.MAX_RESULT_CHARS);
        assertThat(output).endsWith(McpToolOutputLimiter.TRUNCATION_NOTICE);
    }

    @Test
    void excessiveContentBlocksRejectedBeforeProviderDispatch() {
        var result = new McpJsonRpc.ToolCallResult(
                java.util.stream.IntStream.range(0, 65)
                        .mapToObj(i -> new McpJsonRpc.ToolCallContent("text", "x"))
                        .toList(), false);
        assertThatThrownBy(() -> McpToolOutputLimiter.boundedRich(result))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
