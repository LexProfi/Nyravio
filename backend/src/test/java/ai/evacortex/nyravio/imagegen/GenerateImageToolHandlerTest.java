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
package ai.evacortex.nyravio.imagegen;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

import ai.evacortex.nyravio.error.RateLimitException;
import ai.evacortex.nyravio.llm.AccumulatedToolCall;
import ai.evacortex.nyravio.llm.ToolCallResult;
import ai.evacortex.nyravio.llm.ToolDispatchContext;
import ai.evacortex.nyravio.tool.ToolExecutionType;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import tools.jackson.databind.ObjectMapper;

@ExtendWith(MockitoExtension.class)
class GenerateImageToolHandlerTest {

    @Mock
    private ImageGenerationService imageGenerationService;

    private final ObjectMapper objectMapper = new ObjectMapper();

    @Test
    void toolNameIsGenerateImage() {
        GenerateImageToolHandler handler = new GenerateImageToolHandler(
                imageGenerationService, objectMapper, Runnable::run);
        assertThat(handler.toolName()).isEqualTo("generate_image");
    }

    @Test
    void executionTypeIsResultBack() {
        GenerateImageToolHandler handler = new GenerateImageToolHandler(
                imageGenerationService, objectMapper, Runnable::run);
        assertThat(handler.executionType())
                .isEqualTo(ToolExecutionType.RESULT_BACK);
    }

    @Test
    void toolDefinitionIsNotNull() {
        GenerateImageToolHandler handler = new GenerateImageToolHandler(
                imageGenerationService, objectMapper, Runnable::run);
        assertThat(handler.toolDefinition()).isNotNull();
        assertThat(handler.toolDefinition().name())
                .isEqualTo("generate_image");
        assertThat(handler.toolDefinition().parametersSchema())
                .contains("prompt");
    }

    @Test
    void happyPathReturnsSuccess() throws Exception {
        GenerateImageToolHandler handler = new GenerateImageToolHandler(
                imageGenerationService, objectMapper, Runnable::run);

        ImageGenerationServiceResult result =
                new ImageGenerationServiceResult(List.of(
                        new ImageGenerationResultEntry(
                                "img-1", "tenant/t1/shared/gen-test.png",
                                "image/png", 1024, 1024, 50000,
                                "revised prompt")));
        when(imageGenerationService.generateImages(any()))
                .thenReturn(result);

        AccumulatedToolCall call = new AccumulatedToolCall(
                0, "tc-1", "generate_image",
                "{\"prompt\":\"A cat on the moon\"}");
        ToolDispatchContext context = new ToolDispatchContext(
                "t1", "u1", null, "corr-1", "conv-1", Map.of());

        ToolCallResult toolResult = handler.execute(call, context).join();

        assertThat(toolResult).isInstanceOf(ToolCallResult.Success.class);
        ToolCallResult.Success success = (ToolCallResult.Success) toolResult;
        assertThat(success.content()).contains("img-1");
        assertThat(success.content()).contains("image/png");
    }

    @Test
    void missingPromptReturnsFailure() throws Exception {
        GenerateImageToolHandler handler = new GenerateImageToolHandler(
                imageGenerationService, objectMapper, Runnable::run);

        AccumulatedToolCall call = new AccumulatedToolCall(
                0, "tc-1", "generate_image", "{}");
        ToolDispatchContext context = new ToolDispatchContext(
                "t1", "u1", null, "corr-1", "conv-1", Map.of());

        ToolCallResult toolResult = handler.execute(call, context).join();

        assertThat(toolResult).isInstanceOf(ToolCallResult.Failure.class);
        ToolCallResult.Failure failure = (ToolCallResult.Failure) toolResult;
        assertThat(failure.errorMessage()).contains("prompt");
    }

    @Test
    void rateLimitExceptionReturnsFailure() throws Exception {
        GenerateImageToolHandler handler = new GenerateImageToolHandler(
                imageGenerationService, objectMapper, Runnable::run);

        when(imageGenerationService.generateImages(any()))
                .thenThrow(new RateLimitException("quota exceeded", 3600));

        AccumulatedToolCall call = new AccumulatedToolCall(
                0, "tc-1", "generate_image",
                "{\"prompt\":\"A test\"}");
        ToolDispatchContext context = new ToolDispatchContext(
                "t1", "u1", null, "corr-1", "conv-1", Map.of());

        ToolCallResult toolResult = handler.execute(call, context).join();

        assertThat(toolResult).isInstanceOf(ToolCallResult.Failure.class);
        ToolCallResult.Failure failure = (ToolCallResult.Failure) toolResult;
        assertThat(failure.errorMessage()).contains("quota exceeded");
    }

    @Test
    void safetyRejectionReturnsFailure() throws Exception {
        GenerateImageToolHandler handler = new GenerateImageToolHandler(
                imageGenerationService, objectMapper, Runnable::run);

        when(imageGenerationService.generateImages(any()))
                .thenThrow(new ImageGenerationException(
                        "content safety policy rejected"));

        AccumulatedToolCall call = new AccumulatedToolCall(
                0, "tc-1", "generate_image",
                "{\"prompt\":\"bad content\"}");
        ToolDispatchContext context = new ToolDispatchContext(
                "t1", "u1", null, "corr-1", "conv-1", Map.of());

        ToolCallResult toolResult = handler.execute(call, context).join();

        assertThat(toolResult).isInstanceOf(ToolCallResult.Failure.class);
        ToolCallResult.Failure failure = (ToolCallResult.Failure) toolResult;
        assertThat(failure.errorMessage()).contains("content safety");
    }

    @Test
    void disabledFeatureReturnsFailure() throws Exception {
        GenerateImageToolHandler handler = new GenerateImageToolHandler(
                imageGenerationService, objectMapper, Runnable::run);

        when(imageGenerationService.generateImages(any()))
                .thenThrow(new ImageGenerationException(
                        "Image generation is not enabled"));

        AccumulatedToolCall call = new AccumulatedToolCall(
                0, "tc-1", "generate_image",
                "{\"prompt\":\"A test\"}");
        ToolDispatchContext context = new ToolDispatchContext(
                "t1", "u1", null, "corr-1", "conv-1", Map.of());

        ToolCallResult toolResult = handler.execute(call, context).join();

        assertThat(toolResult).isInstanceOf(ToolCallResult.Failure.class);
        ToolCallResult.Failure failure = (ToolCallResult.Failure) toolResult;
        assertThat(failure.errorMessage()).contains("not enabled");
    }

    @Test
    void invalidOptionsNeverReachTheImageService() {
        var handler = new GenerateImageToolHandler(imageGenerationService, objectMapper, Runnable::run);
        var context = new ToolDispatchContext("t1", "u1", null, "corr-1", "conv-1", Map.of());
        for (String field : List.of("\"count\":0", "\"count\":1.5", "\"count\":5", "\"style\":\"other\"",
                "\"quality\":false", "\"size\":\"invalid\"")) {
            var call = new AccumulatedToolCall(0, "c", "generate_image", "{\"prompt\":\"Tree\"," + field + "}");
            assertThat(handler.execute(call, context).join()).isInstanceOf(ToolCallResult.Failure.class);
        }
        org.mockito.Mockito.verifyNoInteractions(imageGenerationService);
    }
}
