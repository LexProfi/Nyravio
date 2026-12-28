/*
 * Nyravio — Open-Source AI Workspace
 * SPDX-License-Identifier: Apache-2.0
 */
package ai.evacortex.nyravio.tool;

import static org.assertj.core.api.Assertions.assertThat;
import ai.evacortex.nyravio.llm.AnthropicAdapter;
import ai.evacortex.nyravio.llm.ChatCompletionRequest;
import ai.evacortex.nyravio.llm.GoogleAdapter;
import ai.evacortex.nyravio.llm.LlmRole;
import ai.evacortex.nyravio.llm.LocalAdapter;
import ai.evacortex.nyravio.llm.MessageEntry;
import ai.evacortex.nyravio.llm.OpenAiAdapter;
import ai.evacortex.nyravio.llm.RichToolContent;
import ai.evacortex.nyravio.llm.RichToolOutput;
import java.util.List;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

class McpProviderCompatibilityTest {
    private static final String STORED_CALL =
            "[{\"id\":\"call-one\",\"type\":\"function\","
                    + "\"function\":{\"name\":\"fetch_item\",\"arguments\":\"{}\"}}]";

    private final ObjectMapper mapper = new ObjectMapper();

    private RichToolOutput rich() {
        ObjectNode image = mapper.createObjectNode();
        image.put("type", "image");
        image.put("mimeType", "image/png");
        image.put("data", "aW1n");

        ObjectNode audio = mapper.createObjectNode();
        audio.put("type", "audio");
        audio.put("mimeType", "audio/wav");
        audio.put("data", "YXVkaW8=");

        ObjectNode embedded = mapper.createObjectNode();
        embedded.put("uri", "file:///project/example.txt");
        embedded.put("mimeType", "text/plain");
        embedded.put("text", "embedded resource contents");
        ObjectNode resource = mapper.createObjectNode();
        resource.put("type", "resource");
        resource.set("resource", embedded);

        ObjectNode pdf = mapper.createObjectNode();
        ObjectNode pdfData = mapper.createObjectNode();
        pdfData.put("uri", "file:///project/report.pdf");
        pdfData.put("mimeType", "application/pdf");
        pdfData.put("blob", "JVBERi0x");
        pdf.put("type", "resource");
        pdf.set("resource", pdfData);

        ObjectNode structured = mapper.createObjectNode();
        structured.put("ok", true);
        return new RichToolOutput(
                List.of(
                        new RichToolContent("image", "", image),
                        new RichToolContent("audio", "", audio),
                        new RichToolContent("resource", "", resource),
                        new RichToolContent("resource", "", pdf)),
                false, structured, "complete");
    }

    private ChatCompletionRequest request(String model, String... options) {
        var rich = McpToolOutputLimiter.boundedRich(rich());
        String fallback = McpToolOutputLimiter.normalize(rich);
        return new ChatCompletionRequest(model,
                List.of(
                        new MessageEntry(LlmRole.ASSISTANT, null, null, STORED_CALL),
                        new MessageEntry(LlmRole.TOOL, fallback,
                                "call-one", null, rich)),
                true, null, null, null, null, null, null, new ai.evacortex.nyravio.llm.RequestMetadata(
                        "owner", null, "test").withCapabilities(ai.evacortex.nyravio.model.ModelCapability.parse(
                                String.join(",", options))), null);
    }

    @Test
    void anthropicReceivesImageAndTextButNotUnsupportedAudioPayload() {
        JsonNode root = mapper.readTree(new AnthropicAdapter(mapper)
                .translateRequest(request("claude-sonnet-4-5"), null));
        JsonNode result = root.path("messages").get(1)
                .path("content").get(0).path("content");
        assertThat(result.isArray()).isTrue();
        assertThat(result.get(0).path("text").asString())
                .contains("embedded resource contents", "audio content");
        assertThat(result.get(1).path("type").asString()).isEqualTo("image");
        assertThat(result.get(1).path("source").path("data").asString())
                .isEqualTo("aW1n");
        assertThat(root.toString()).doesNotContain("YXVkaW8=");
    }

    @Test
    void capableGeminiReceivesSupportedImageAndPdfFunctionResponseParts() {
        JsonNode root = mapper.readTree(new GoogleAdapter(mapper)
                .translateRequest(request("registered-model", "MULTIMODAL_TOOL_RESULTS"), null));
        JsonNode response = root.path("contents").get(1).path("parts")
                .get(0).path("functionResponse");
        assertThat(response.path("response").path("structuredContent")
                .path("ok").asBoolean()).isTrue();
        assertThat(response.path("parts").size()).isEqualTo(2);
        assertThat(response.path("parts").get(0).path("inlineData")
                .path("mimeType").asString()).isEqualTo("image/png");
        assertThat(response.path("parts").get(1).path("inlineData")
                .path("mimeType").asString()).isEqualTo("application/pdf");
        assertThat(root.toString()).doesNotContain("YXVkaW8=");
    }

    @Test
    void olderGeminiUsesOnlyTextAndJsonWithoutUnsupportedBinaryParts() {
        JsonNode root = mapper.readTree(new GoogleAdapter(mapper)
                .translateRequest(request("gemini-2.5-pro"), null));
        JsonNode response = root.path("contents").get(1).path("parts")
                .get(0).path("functionResponse");
        assertThat(response.has("parts")).isFalse();
        assertThat(response.path("response").path("content").asString())
                .contains("embedded resource contents");
        assertThat(root.toString()).doesNotContain("aW1n", "YXVkaW8=", "JVBERi0x");
    }

    @Test
    void openAiAndLocalAdaptersRetainBoundedFallbackOnly() {
        String openAi = new OpenAiAdapter(mapper)
                .translateRequest(request("gpt-4o"), null);
        String local = new LocalAdapter(mapper)
                .translateRequest(request("llama3"), null);
        for (String json : List.of(openAi, local)) {
            assertThat(json).contains("embedded resource contents",
                    "audio content", "structuredContent");
            assertThat(json).doesNotContain("aW1n", "YXVkaW8=", "JVBERi0x");
            JsonNode node = mapper.readTree(json);
            assertThat(node.path("messages").get(1)
                    .path("role").asString()).isEqualTo("tool");
        }
    }
}
