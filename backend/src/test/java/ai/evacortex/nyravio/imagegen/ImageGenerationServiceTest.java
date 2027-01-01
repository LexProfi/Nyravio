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

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

import ai.evacortex.nyravio.admin.AdminConfigService;
import ai.evacortex.nyravio.llm.*;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

class ImageGenerationServiceTest {
    final ObjectMapper mapper = new ObjectMapper();
    final AdminConfigService admin = mock(AdminConfigService.class);
    final ProviderCatalogueService catalogue = mock(ProviderCatalogueService.class);
    final ImageProviderConnectionResolver resolver = new ImageProviderConnectionResolver(catalogue);
    final ImageRateLimiter quota = mock(ImageRateLimiter.class);
    final ImageGenerationProviderAdapter adapter = mock(ImageGenerationProviderAdapter.class);
    final ImageStorage storage = mock(ImageStorage.class);
    final ImageGenerationService service = new ImageGenerationService(adapter, storage, mock(ImageAccess.class),
            new ContentSafetyFilter(), quota, resolver, admin, mapper);
    final ImageGenerationConfig policy = new ImageGenerationConfig(true, "openai", 20, 3, true, List.of("blocked"),
            2, List.of("1024x1024"), "1024x1024", "medium", "", 60, 30, "7", "https://images.example", "custom", "png");

    ImageGenerationServiceTest() {
        when(admin.read("image_generation")).thenReturn(Optional.of(mapper.valueToTree(policy)));
    }

    private ProviderConnection provider(int id, boolean enabled, String url) {
        return new ProviderConnection(ProviderType.OPENAI_COMPATIBLE, id, url, "synthetic", AuthStrategy.BEARER_TOKEN,
                enabled, List.of("custom"), List.of(), null, null);
    }

    private ImageGenerationServiceRequest request(String prompt, String size, int count) {
        return new ImageGenerationServiceRequest(prompt, size, null, null, count, "t", "u", "thread",
                null, policy, null, null);
    }

    @Test void invalidOrUnsafeInputNeverReachesQuotaOrTransport() {
        for (var request : List.of(request("blocked", null, 1), request(null, null, 1), request("  ", null, 1),
                request("sample", "512x512", 1), request("sample", null, 3), request("sample", null, 0))) {
            assertThatThrownBy(() -> service.generateImages(request)).isInstanceOf(ImageGenerationException.class);
        }
        verifyNoInteractions(adapter, quota);
    }

    @Test void stalePolicyOrMissingThreadCannotDispatch() {
        var invalid = new ImageGenerationServiceRequest("x", null, null, null, 1, "t", "u", null, null, policy, null, null);
        assertThatThrownBy(() -> service.generateImages(invalid)).isInstanceOf(ImageGenerationException.class);
        when(admin.read("image_generation")).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.generateImages(request("cat", null, 1))).isInstanceOf(ImageGenerationException.class);
        verifyNoInteractions(adapter, quota);
    }

    @Test void neverFallsBackAfterRemovalReplacementOrDisablement() {
        var a = provider(7, true, policy.endpoint());
        var b = provider(3, true, "https://other.example");
        when(catalogue.getCatalogue()).thenReturn(List.of(b,a), List.of(a,b), List.of(b),
                List.of(b,provider(7,false,policy.endpoint())), List.of(provider(7,true,b.baseUrl())));
        assertThat(resolver.resolve(policy)).contains(a);
        assertThat(resolver.resolve(policy)).contains(a);
        for (int i=0;i<3;i++) assertThat(resolver.resolve(policy)).isEmpty();
    }

    @Test void rechecksDestinationAfterQuotaAndReleasesUndispatchedCapacity() {
        when(catalogue.getCatalogue()).thenReturn(List.of(provider(7,true,policy.endpoint())), List.of());
        when(quota.reserve("t", "u", 1, policy)).thenReturn("id");
        assertThatThrownBy(() -> service.generateImages(request("cat", null, 1))).isInstanceOf(ImageGenerationException.class);
        verify(quota).released("t","id");
        verifyNoInteractions(adapter);
    }

    @Test void releasesOnlyDefiniteRefusalsAndKeepsAnUnknownDispatchCharged() {
        var target = provider(7,true,policy.endpoint());
        when(catalogue.getCatalogue()).thenReturn(List.of(target));
        when(quota.reserve("t","u",1,policy)).thenReturn("local", "uncertain");
        when(adapter.generate(any(),eq(target))).thenThrow(new ImageGenerationException.Refused("not sent"))
                .thenThrow(new ImageGenerationException("UNKNOWN: disconnected"));
        for (int i = 0; i < 2; i++) {
            assertThatThrownBy(() -> service.generateImages(request("cat", null, 1)))
                    .isInstanceOf(ImageGenerationException.class);
        }
        verify(quota).released("t","local");
        verify(quota, org.mockito.Mockito.never()).released("t","uncertain");
        verifyNoInteractions(storage);
    }

    @Test void sendsOriginalPromptOnceAndRetainsMeasuredUsageOnPartialSuccess() {
        var target = provider(7,true,policy.endpoint());
        when(catalogue.getCatalogue()).thenReturn(List.of(target));
        when(quota.reserve("t","u",2,policy)).thenReturn("id");
        var result = new ImageGenerationResult(List.of(new GeneratedImageData(new byte[1],"image/png",1024,1024,null)), 3L, null, null);
        var original = request("Write «Маяк 7»", null, 2);
        when(adapter.generate(any(),eq(target))).thenReturn(result);
        service.generateImages(original);
        verify(adapter).generate(new ImageGenerationRequest(original.prompt(), "1024x1024", "medium", null,
                2, "custom", 60, "png", null), target);
        verify(quota).received("t","id",result);
        verify(storage).save(original,result,"id","1024x1024","medium");
    }
}
