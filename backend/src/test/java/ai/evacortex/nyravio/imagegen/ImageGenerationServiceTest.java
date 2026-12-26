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
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeast;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ai.evacortex.nyravio.admin.AdminConfigService;
import ai.evacortex.nyravio.llm.AuthStrategy;
import ai.evacortex.nyravio.llm.ConnectionTimeouts;
import ai.evacortex.nyravio.llm.ProviderConnection;
import ai.evacortex.nyravio.llm.ProviderType;
import ai.evacortex.nyravio.storage.FileStorageService;
import ai.evacortex.nyravio.storage.WriteResult;
import ai.evacortex.nyravio.task.BackgroundTaskService;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

@ExtendWith(MockitoExtension.class)
class ImageGenerationServiceTest {

    @Mock
    private ImageGenerationProviderAdapter adapter;
    @Mock
    private FileStorageService fileStorageService;
    @Mock
    private GeneratedImageRepository repository;
    @Mock
    private ContentSafetyFilter safetyFilter;
    @Mock
    private ImageRateLimiter rateLimiter;
    @Mock
    private ImageProviderConnectionResolver connectionResolver;
    @Mock
    private AdminConfigService adminConfigService;
    @Mock
    private BackgroundTaskService backgroundTaskService;

    private final ObjectMapper objectMapper = new ObjectMapper();
    private ImageGenerationService service;

    @BeforeEach
    void setUp() {
        service = new ImageGenerationService(
                List.of(adapter),
                fileStorageService, repository,
                safetyFilter, rateLimiter, connectionResolver,
                adminConfigService, objectMapper,
                backgroundTaskService);
    }

    @Test
    void happyPathGeneratesAndStoresImage() {
        configureEnabled();
        when(adapter.providerName()).thenReturn("openai");
        when(safetyFilter.checkPrompt(anyString(), any()))
                .thenReturn(ContentSafetyFilter.FilterResult.pass());
        when(connectionResolver.resolve("openai"))
                .thenReturn(Optional.of(connection()));
        when(backgroundTaskService.generateImagePrompt("A cat", "t1", "u1", null, "thread-1"))
                .thenReturn("A fluffy orange tabby cat");

        byte[] imageData = new byte[]{(byte) 0x89, 0x50, 0x4E, 0x47};
        when(adapter.generate(any(), any()))
                .thenReturn(new ImageGenerationResult(List.of(
                        new GeneratedImageData(
                                imageData, "image/png", 1024, 1024,
                                "revised"))));
        when(fileStorageService.write(anyString(), any()))
                .thenReturn(new WriteResult(4, "image/png"));
        when(repository.save(any())).thenAnswer(inv -> inv.getArgument(0));

        ImageGenerationServiceRequest req = new ImageGenerationServiceRequest(
                "A cat", "1024x1024", "standard", "natural",
                1, "t1", "u1", "thread-1", null);

        ImageGenerationServiceResult result = service.generateImages(req);

        assertThat(result.entries()).hasSize(1);
        assertThat(result.entries().getFirst().mimeType())
                .isEqualTo("image/png");
        assertThat(result.entries().getFirst().revisedPrompt())
                .isEqualTo("revised");

        ArgumentCaptor<ImageGenerationRequest> reqCaptor =
                ArgumentCaptor.forClass(ImageGenerationRequest.class);
        verify(adapter).generate(reqCaptor.capture(), any());
        assertThat(reqCaptor.getValue().prompt())
                .isEqualTo("A fluffy orange tabby cat");

        verify(fileStorageService).write(anyString(), eq(imageData));
        verify(repository).save(any(GeneratedImage.class));
        verify(rateLimiter).checkTenantQuota(eq("t1"), eq(1), any());
        verify(rateLimiter).checkUserRate(eq("t1"), eq("u1"), eq(1), any());
    }

    @Test
    void throwsWhenDisabled() {
        configureDisabled();

        ImageGenerationServiceRequest req = new ImageGenerationServiceRequest(
                "A cat", null, null, null, 1, "t1", "u1", "thread-1", null);

        assertThatThrownBy(() -> service.generateImages(req))
                .isInstanceOf(ImageGenerationException.class)
                .hasMessageContaining("not enabled");
    }

    @Test
    void throwsWhenSafetyRejects() {
        configureEnabled();
        when(safetyFilter.checkPrompt(anyString(), any()))
                .thenReturn(ContentSafetyFilter.FilterResult.reject(
                        "blocked by safety"));

        ImageGenerationServiceRequest req = new ImageGenerationServiceRequest(
                "bad content", null, null, null,
                1, "t1", "u1", "thread-1", null);

        assertThatThrownBy(() -> service.generateImages(req))
                .isInstanceOf(ImageGenerationException.class)
                .hasMessageContaining("blocked by safety");
    }

    @Test
    void throwsWhenNoProviderConnection() {
        configureEnabled();
        when(adapter.providerName()).thenReturn("openai");
        when(safetyFilter.checkPrompt(anyString(), any()))
                .thenReturn(ContentSafetyFilter.FilterResult.pass());
        when(connectionResolver.resolve("openai"))
                .thenReturn(Optional.empty());

        ImageGenerationServiceRequest req = new ImageGenerationServiceRequest(
                "A cat", null, null, null,
                1, "t1", "u1", "thread-1", null);

        assertThatThrownBy(() -> service.generateImages(req))
                .isInstanceOf(ImageGenerationException.class)
                .hasMessageContaining("No provider connection");
    }

    @Test
    void clampsCountToMax() {
        configureEnabled();
        when(adapter.providerName()).thenReturn("openai");
        when(safetyFilter.checkPrompt(anyString(), any()))
                .thenReturn(ContentSafetyFilter.FilterResult.pass());
        when(connectionResolver.resolve("openai"))
                .thenReturn(Optional.of(connection()));

        byte[] imageData = new byte[]{1, 2, 3};
        when(adapter.generate(any(), any()))
                .thenReturn(new ImageGenerationResult(List.of(
                        new GeneratedImageData(
                                imageData, "image/png", 1024, 1024,
                                null))));
        when(fileStorageService.write(anyString(), any()))
                .thenReturn(new WriteResult(3, "image/png"));
        when(repository.save(any())).thenAnswer(inv -> inv.getArgument(0));

        ImageGenerationServiceRequest req = new ImageGenerationServiceRequest(
                "test", null, null, null,
                10, "t1", "u1", "thread-1", null);

        service.generateImages(req);

        ArgumentCaptor<ImageGenerationRequest> captor =
                ArgumentCaptor.forClass(ImageGenerationRequest.class);
        verify(adapter).generate(captor.capture(), any());
        assertThat(captor.getValue().count()).isEqualTo(4);
    }

    @Test
    void invalidSizeFallsBackToDefault() {
        configureEnabled();
        when(adapter.providerName()).thenReturn("openai");
        when(safetyFilter.checkPrompt(anyString(), any()))
                .thenReturn(ContentSafetyFilter.FilterResult.pass());
        when(connectionResolver.resolve("openai"))
                .thenReturn(Optional.of(connection()));

        byte[] imageData = new byte[]{1, 2, 3};
        when(adapter.generate(any(), any()))
                .thenReturn(new ImageGenerationResult(List.of(
                        new GeneratedImageData(
                                imageData, "image/png", 1024, 1024,
                                null))));
        when(fileStorageService.write(anyString(), any()))
                .thenReturn(new WriteResult(3, "image/png"));
        when(repository.save(any())).thenAnswer(inv -> inv.getArgument(0));

        ImageGenerationServiceRequest req = new ImageGenerationServiceRequest(
                "test", "999x999", null, null,
                1, "t1", "u1", "thread-1", null);

        service.generateImages(req);

        ArgumentCaptor<ImageGenerationRequest> captor =
                ArgumentCaptor.forClass(ImageGenerationRequest.class);
        verify(adapter).generate(captor.capture(), any());
        assertThat(captor.getValue().size()).isEqualTo("1024x1024");
    }

    @Test
    void throwsWhenPromptIsBlank() {
        configureEnabled();

        ImageGenerationServiceRequest req = new ImageGenerationServiceRequest(
                "   ", null, null, null, 1, "t1", "u1", "thread-1", null);

        assertThatThrownBy(() -> service.generateImages(req))
                .isInstanceOf(ImageGenerationException.class)
                .hasMessageContaining("prompt must not be empty");
    }

    @Test
    void throwsWhenPromptIsNull() {
        configureEnabled();

        ImageGenerationServiceRequest req = new ImageGenerationServiceRequest(
                null, null, null, null, 1, "t1", "u1", "thread-1", null);

        assertThatThrownBy(() -> service.generateImages(req))
                .isInstanceOf(ImageGenerationException.class)
                .hasMessageContaining("prompt must not be empty");
    }

    @Test
    void throwsWhenThreadIdIsNull() {
        configureEnabled();

        ImageGenerationServiceRequest req = new ImageGenerationServiceRequest(
                "A cat", null, null, null, 1, "t1", "u1", null, null);

        assertThatThrownBy(() -> service.generateImages(req))
                .isInstanceOf(ImageGenerationException.class)
                .hasMessageContaining("requires a thread context");
    }

    @Test
    void cleansUpFilesAndRecordsOnStorageFailure() {
        configureEnabled();
        when(adapter.providerName()).thenReturn("openai");
        when(safetyFilter.checkPrompt(anyString(), any()))
                .thenReturn(ContentSafetyFilter.FilterResult.pass());
        when(connectionResolver.resolve("openai"))
                .thenReturn(Optional.of(connection()));

        byte[] imageData = new byte[]{1, 2, 3};
        when(adapter.generate(any(), any()))
                .thenReturn(new ImageGenerationResult(List.of(
                        new GeneratedImageData(
                                imageData, "image/png", 1024, 1024, null),
                        new GeneratedImageData(
                                imageData, "image/png", 1024, 1024, null))));
        when(fileStorageService.write(anyString(), any()))
                .thenReturn(new WriteResult(3, "image/png"));
        when(repository.save(any()))
                .thenAnswer(inv -> inv.getArgument(0))
                .thenThrow(new RuntimeException("DB error"));

        ImageGenerationServiceRequest req = new ImageGenerationServiceRequest(
                "test", "1024x1024", null, null,
                2, "t1", "u1", "thread-1", null);

        assertThatThrownBy(() -> service.generateImages(req))
                .isInstanceOf(ImageGenerationException.class)
                .hasMessageContaining("Failed to store");

        verify(fileStorageService, atLeast(1)).delete(anyString());
        verify(repository).deleteAllById(any());
    }

    @Test
    void promptEnhancementFailureFallsBackToOriginal() {
        configureEnabled();
        when(adapter.providerName()).thenReturn("openai");
        when(safetyFilter.checkPrompt(anyString(), any()))
                .thenReturn(ContentSafetyFilter.FilterResult.pass());
        when(connectionResolver.resolve("openai"))
                .thenReturn(Optional.of(connection()));
        when(backgroundTaskService.generateImagePrompt("A cat", "t1", "u1", null, "thread-1"))
                .thenThrow(new RuntimeException("LLM down"));

        byte[] imageData = new byte[]{1, 2, 3};
        when(adapter.generate(any(), any()))
                .thenReturn(new ImageGenerationResult(List.of(
                        new GeneratedImageData(
                                imageData, "image/png", 1024, 1024, null))));
        when(fileStorageService.write(anyString(), any()))
                .thenReturn(new WriteResult(3, "image/png"));
        when(repository.save(any())).thenAnswer(inv -> inv.getArgument(0));

        ImageGenerationServiceRequest req = new ImageGenerationServiceRequest(
                "A cat", null, null, null,
                1, "t1", "u1", "thread-1", null);

        ImageGenerationServiceResult result = service.generateImages(req);
        assertThat(result.entries()).hasSize(1);

        ArgumentCaptor<ImageGenerationRequest> captor =
                ArgumentCaptor.forClass(ImageGenerationRequest.class);
        verify(adapter).generate(captor.capture(), any());
        assertThat(captor.getValue().prompt()).isEqualTo("A cat");
    }

    @Test
    void promptEnhancementReturnsNullUsesOriginal() {
        configureEnabled();
        when(adapter.providerName()).thenReturn("openai");
        when(safetyFilter.checkPrompt(anyString(), any()))
                .thenReturn(ContentSafetyFilter.FilterResult.pass());
        when(connectionResolver.resolve("openai"))
                .thenReturn(Optional.of(connection()));
        when(backgroundTaskService.generateImagePrompt("A cat", "t1", "u1", null, "thread-1"))
                .thenReturn(null);

        byte[] imageData = new byte[]{1, 2, 3};
        when(adapter.generate(any(), any()))
                .thenReturn(new ImageGenerationResult(List.of(
                        new GeneratedImageData(
                                imageData, "image/png", 1024, 1024, null))));
        when(fileStorageService.write(anyString(), any()))
                .thenReturn(new WriteResult(3, "image/png"));
        when(repository.save(any())).thenAnswer(inv -> inv.getArgument(0));

        ImageGenerationServiceRequest req = new ImageGenerationServiceRequest(
                "A cat", null, null, null,
                1, "t1", "u1", "thread-1", null);

        ImageGenerationServiceResult result = service.generateImages(req);
        assertThat(result.entries()).hasSize(1);

        ArgumentCaptor<ImageGenerationRequest> captor =
                ArgumentCaptor.forClass(ImageGenerationRequest.class);
        verify(adapter).generate(captor.capture(), any());
        assertThat(captor.getValue().prompt()).isEqualTo("A cat");
    }

    @Test
    void enhancedPromptStoredInEntity() {
        configureEnabled();
        when(adapter.providerName()).thenReturn("openai");
        when(safetyFilter.checkPrompt(anyString(), any()))
                .thenReturn(ContentSafetyFilter.FilterResult.pass());
        when(connectionResolver.resolve("openai"))
                .thenReturn(Optional.of(connection()));
        when(backgroundTaskService.generateImagePrompt("A dog", "t1", "u1", null, "thread-1"))
                .thenReturn("A golden retriever playing fetch");

        byte[] imageData = new byte[]{1, 2, 3};
        when(adapter.generate(any(), any()))
                .thenReturn(new ImageGenerationResult(List.of(
                        new GeneratedImageData(
                                imageData, "image/png", 1024, 1024, null))));
        when(fileStorageService.write(anyString(), any()))
                .thenReturn(new WriteResult(3, "image/png"));
        when(repository.save(any())).thenAnswer(inv -> inv.getArgument(0));

        ImageGenerationServiceRequest req = new ImageGenerationServiceRequest(
                "A dog", null, null, null,
                1, "t1", "u1", "thread-1", null);

        service.generateImages(req);

        ArgumentCaptor<GeneratedImage> entityCaptor =
                ArgumentCaptor.forClass(GeneratedImage.class);
        verify(repository).save(entityCaptor.capture());
        assertThat(entityCaptor.getValue().getGenerationPrompt())
                .isEqualTo("A golden retriever playing fetch");
        assertThat(entityCaptor.getValue().getRevisedPrompt())
                .isEqualTo("A golden retriever playing fetch");
    }

    @Test
    void promptEnhancementBlankUsesOriginal() {
        configureEnabled();
        when(adapter.providerName()).thenReturn("openai");
        when(safetyFilter.checkPrompt(anyString(), any()))
                .thenReturn(ContentSafetyFilter.FilterResult.pass());
        when(connectionResolver.resolve("openai"))
                .thenReturn(Optional.of(connection()));
        when(backgroundTaskService.generateImagePrompt("A cat", "t1", "u1", null, "thread-1"))
                .thenReturn("   ");

        byte[] imageData = new byte[]{1, 2, 3};
        when(adapter.generate(any(), any()))
                .thenReturn(new ImageGenerationResult(List.of(
                        new GeneratedImageData(
                                imageData, "image/png", 1024, 1024, null))));
        when(fileStorageService.write(anyString(), any()))
                .thenReturn(new WriteResult(3, "image/png"));
        when(repository.save(any())).thenAnswer(inv -> inv.getArgument(0));

        ImageGenerationServiceRequest req = new ImageGenerationServiceRequest(
                "A cat", null, null, null,
                1, "t1", "u1", "thread-1", null);

        service.generateImages(req);

        ArgumentCaptor<ImageGenerationRequest> captor =
                ArgumentCaptor.forClass(ImageGenerationRequest.class);
        verify(adapter).generate(captor.capture(), any());
        assertThat(captor.getValue().prompt()).isEqualTo("A cat");
    }

    @Test
    void enhancedPromptRejectedBySafetyFallsBackToOriginal() {
        configureEnabled();
        when(adapter.providerName()).thenReturn("openai");
        when(safetyFilter.checkPrompt(eq("A cat"), any()))
                .thenReturn(ContentSafetyFilter.FilterResult.pass());
        when(safetyFilter.checkPrompt(eq("unsafe enhanced prompt"), any()))
                .thenReturn(ContentSafetyFilter.FilterResult.reject(
                        "blocked"));
        when(connectionResolver.resolve("openai"))
                .thenReturn(Optional.of(connection()));
        when(backgroundTaskService.generateImagePrompt("A cat", "t1", "u1", null, "thread-1"))
                .thenReturn("unsafe enhanced prompt");

        byte[] imageData = new byte[]{1, 2, 3};
        when(adapter.generate(any(), any()))
                .thenReturn(new ImageGenerationResult(List.of(
                        new GeneratedImageData(
                                imageData, "image/png", 1024, 1024, null))));
        when(fileStorageService.write(anyString(), any()))
                .thenReturn(new WriteResult(3, "image/png"));
        when(repository.save(any())).thenAnswer(inv -> inv.getArgument(0));

        ImageGenerationServiceRequest req = new ImageGenerationServiceRequest(
                "A cat", null, null, null,
                1, "t1", "u1", "thread-1", null);

        ImageGenerationServiceResult result = service.generateImages(req);
        assertThat(result.entries()).hasSize(1);

        ArgumentCaptor<ImageGenerationRequest> captor =
                ArgumentCaptor.forClass(ImageGenerationRequest.class);
        verify(adapter).generate(captor.capture(), any());
        assertThat(captor.getValue().prompt()).isEqualTo("A cat");
    }

    @Test
    void enhancedPromptRevisedPromptConsistentInDtoAndEntity() {
        configureEnabled();
        when(adapter.providerName()).thenReturn("openai");
        when(safetyFilter.checkPrompt(anyString(), any()))
                .thenReturn(ContentSafetyFilter.FilterResult.pass());
        when(connectionResolver.resolve("openai"))
                .thenReturn(Optional.of(connection()));
        when(backgroundTaskService.generateImagePrompt("A bird", "t1", "u1", null, "thread-1"))
                .thenReturn("A colorful parrot");

        byte[] imageData = new byte[]{1, 2, 3};
        when(adapter.generate(any(), any()))
                .thenReturn(new ImageGenerationResult(List.of(
                        new GeneratedImageData(
                                imageData, "image/png", 1024, 1024, null))));
        when(fileStorageService.write(anyString(), any()))
                .thenReturn(new WriteResult(3, "image/png"));
        when(repository.save(any())).thenAnswer(inv -> inv.getArgument(0));

        ImageGenerationServiceRequest req = new ImageGenerationServiceRequest(
                "A bird", null, null, null,
                1, "t1", "u1", "thread-1", null);

        ImageGenerationServiceResult result = service.generateImages(req);
        assertThat(result.entries()).hasSize(1);
        assertThat(result.entries().getFirst().revisedPrompt())
                .isEqualTo("A colorful parrot");

        ArgumentCaptor<GeneratedImage> entityCaptor =
                ArgumentCaptor.forClass(GeneratedImage.class);
        verify(repository).save(entityCaptor.capture());
        assertThat(entityCaptor.getValue().getRevisedPrompt())
                .isEqualTo("A colorful parrot");
    }

    private void configureEnabled() {
        ObjectNode node = objectMapper.createObjectNode();
        node.put("enabled", true);
        when(adminConfigService.read(ImageGenerationConfig.CONFIG_KEY))
                .thenReturn(Optional.of(node));
    }

    private void configureDisabled() {
        when(adminConfigService.read(ImageGenerationConfig.CONFIG_KEY))
                .thenReturn(Optional.empty());
    }

    private static ProviderConnection connection() {
        return new ProviderConnection(
                ProviderType.OPENAI_COMPATIBLE, 0,
                "https://api.openai.com", "sk-test",
                AuthStrategy.BEARER_TOKEN, true,
                List.of(), List.of(), Map.of(),
                new ConnectionTimeouts(5L, 60L, null));
    }
}
