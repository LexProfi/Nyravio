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

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import reactor.core.publisher.Flux;
import reactor.test.StepVerifier;

class PromptPipelineTest {

    @Test
    void emptyStagesReturnsRequestUnchanged() {
        PromptPipeline pipeline = new PromptPipeline(List.of());
        ChatCompletionRequest request = minimalRequest("gpt-4o");

        ChatCompletionRequest result =
                pipeline.applyPreDispatch(request, testRoute());

        assertThat(result).isSameAs(request);
    }

    @Test
    void nullStagesReturnsRequestUnchanged() {
        PromptPipeline pipeline = new PromptPipeline(null);
        ChatCompletionRequest request = minimalRequest("gpt-4o");

        ChatCompletionRequest result =
                pipeline.applyPreDispatch(request, testRoute());

        assertThat(result).isSameAs(request);
    }

    @Test
    void stagesRunInPriorityOrder() {
        List<String> executionOrder = new ArrayList<>();

        PipelineStage stageB = new PipelineStage() {
            @Override
            public int priority() { return 20; }

            @Override
            public ChatCompletionRequest preDispatch(
                    ChatCompletionRequest request, ProviderRoute route) {
                executionOrder.add("B");
                return request;
            }
        };

        PipelineStage stageA = new PipelineStage() {
            @Override
            public int priority() { return 5; }

            @Override
            public ChatCompletionRequest preDispatch(
                    ChatCompletionRequest request, ProviderRoute route) {
                executionOrder.add("A");
                return request;
            }
        };

        PipelineStage stageC = new PipelineStage() {
            @Override
            public int priority() { return 50; }

            @Override
            public ChatCompletionRequest preDispatch(
                    ChatCompletionRequest request, ProviderRoute route) {
                executionOrder.add("C");
                return request;
            }
        };

        PromptPipeline pipeline =
                new PromptPipeline(List.of(stageC, stageA, stageB));
        pipeline.applyPreDispatch(minimalRequest("gpt-4o"), testRoute());

        assertThat(executionOrder).containsExactly("A", "B", "C");
    }

    @Test
    void stageTransformsRequest() {
        PipelineStage stage = new PipelineStage() {
            @Override
            public int priority() { return 10; }

            @Override
            public ChatCompletionRequest preDispatch(
                    ChatCompletionRequest request, ProviderRoute route) {
                return new ChatCompletionRequest(
                        "transformed-model",
                        request.messages(),
                        request.streaming(),
                        request.samplingParameters(),
                        request.maxOutputTokens(),
                        request.tools(),
                        request.responseFormat(),
                        request.thinkingBudget(),
                        request.routingHints(),
                        request.metadata(),
                        request.auxiliaryFields());
            }
        };

        PromptPipeline pipeline = new PromptPipeline(List.of(stage));
        ChatCompletionRequest result =
                pipeline.applyPreDispatch(
                        minimalRequest("gpt-4o"), testRoute());

        assertThat(result.modelIdentifier())
                .isEqualTo("transformed-model");
    }

    @Test
    void stageExceptionSkipsStagePreservesRequest() {
        PipelineStage throwingStage = new PipelineStage() {
            @Override
            public int priority() { return 5; }

            @Override
            public ChatCompletionRequest preDispatch(
                    ChatCompletionRequest request, ProviderRoute route) {
                throw new RuntimeException("Stage failed");
            }
        };

        PipelineStage normalStage = new PipelineStage() {
            @Override
            public int priority() { return 10; }

            @Override
            public ChatCompletionRequest preDispatch(
                    ChatCompletionRequest request, ProviderRoute route) {
                return new ChatCompletionRequest(
                        "after-throw",
                        request.messages(),
                        request.streaming(),
                        request.samplingParameters(),
                        request.maxOutputTokens(),
                        request.tools(),
                        request.responseFormat(),
                        request.thinkingBudget(),
                        request.routingHints(),
                        request.metadata(),
                        request.auxiliaryFields());
            }
        };

        PromptPipeline pipeline = new PromptPipeline(
                List.of(throwingStage, normalStage));
        ChatCompletionRequest result =
                pipeline.applyPreDispatch(
                        minimalRequest("gpt-4o"), testRoute());

        assertThat(result.modelIdentifier()).isEqualTo("after-throw");
    }

    @Test
    void optionalIllegalStateIsSkippedButCancellationIsPropagated() {
        PipelineStage optional = new PipelineStage() {
            @Override public int priority() { return 1; }
            @Override public ChatCompletionRequest preDispatch(ChatCompletionRequest request, ProviderRoute route) {
                throw new IllegalStateException("optional discovery failed");
            }
            @Override public ChatCompletionRequest beforeModelDispatch(ChatCompletionRequest request, ProviderRoute route) {
                throw new java.util.concurrent.CancellationException("cancelled");
            }
        };
        var pipeline = new PromptPipeline(List.of(optional));
        var request = minimalRequest("gpt-4o");
        assertThat(pipeline.applyPreDispatch(request, testRoute())).isSameAs(request);
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> pipeline.validateFinalRequest(request, testRoute()))
                .isInstanceOf(java.util.concurrent.CancellationException.class);
    }

    @Test
    void requiredStageFailureIsNotSuppressed() {
        PipelineStage required = new PipelineStage() {
            @Override public int priority() { return 1; }
            @Override public boolean required() { return true; }
            @Override public ChatCompletionRequest preDispatch(
                    ChatCompletionRequest request, ProviderRoute route) {
                throw new IllegalStateException("integrity failure");
            }
        };
        PromptPipeline pipeline = new PromptPipeline(List.of(required));
        org.assertj.core.api.Assertions.assertThatThrownBy(
                () -> pipeline.applyPreDispatch(minimalRequest("gpt-4o"), testRoute()))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void stageReturningNullIsSkipped() {
        PipelineStage nullStage = new PipelineStage() {
            @Override
            public int priority() { return 5; }

            @Override
            public ChatCompletionRequest preDispatch(
                    ChatCompletionRequest request, ProviderRoute route) {
                return null;
            }
        };

        PipelineStage normalStage = new PipelineStage() {
            @Override
            public int priority() { return 10; }

            @Override
            public ChatCompletionRequest preDispatch(
                    ChatCompletionRequest request, ProviderRoute route) {
                return new ChatCompletionRequest(
                        "after-null",
                        request.messages(),
                        request.streaming(),
                        request.samplingParameters(),
                        request.maxOutputTokens(),
                        request.tools(),
                        request.responseFormat(),
                        request.thinkingBudget(),
                        request.routingHints(),
                        request.metadata(),
                        request.auxiliaryFields());
            }
        };

        PromptPipeline pipeline = new PromptPipeline(
                List.of(nullStage, normalStage));
        ChatCompletionRequest result =
                pipeline.applyPreDispatch(
                        minimalRequest("gpt-4o"), testRoute());

        assertThat(result.modelIdentifier()).isEqualTo("after-null");
    }

    @Test
    void wrapStreamReturnsUnchangedForEmptyStages() {
        PromptPipeline pipeline = new PromptPipeline(List.of());
        Flux<StreamEvent> stream = Flux.just(
                new StreamEvent.ContentDelta("Hello"));

        StepVerifier.create(pipeline.wrapStream(stream))
                .expectNext(new StreamEvent.ContentDelta("Hello"))
                .verifyComplete();
    }

    @Test
    void wrapStreamPerChunkTransforms() {
        PipelineStage stage = new PipelineStage() {
            @Override
            public int priority() { return 10; }

            @Override
            public ChatCompletionRequest preDispatch(
                    ChatCompletionRequest request, ProviderRoute route) {
                return request;
            }

            @Override
            public Optional<StreamEvent> perChunk(StreamEvent event) {
                if (event instanceof StreamEvent.ContentDelta cd) {
                    return Optional.of(
                            new StreamEvent.ContentDelta(
                                    cd.text().toUpperCase(
                                            Locale.ROOT)));
                }
                return Optional.of(event);
            }
        };

        PromptPipeline pipeline = new PromptPipeline(List.of(stage));
        Flux<StreamEvent> stream = Flux.just(
                new StreamEvent.ContentDelta("hello"),
                new StreamEvent.FinishEvent(
                        FinishReason.STOP, null));

        StepVerifier.create(pipeline.wrapStream(stream))
                .expectNext(new StreamEvent.ContentDelta("HELLO"))
                .expectNext(new StreamEvent.FinishEvent(
                        FinishReason.STOP, null))
                .verifyComplete();
    }

    @Test
    void wrapStreamPerChunkFiltersOutEvents() {
        PipelineStage stage = new PipelineStage() {
            @Override
            public int priority() { return 10; }

            @Override
            public ChatCompletionRequest preDispatch(
                    ChatCompletionRequest request, ProviderRoute route) {
                return request;
            }

            @Override
            public Optional<StreamEvent> perChunk(StreamEvent event) {
                if (event instanceof StreamEvent.ThinkingDelta) {
                    return Optional.empty();
                }
                return Optional.of(event);
            }
        };

        PromptPipeline pipeline = new PromptPipeline(List.of(stage));
        Flux<StreamEvent> stream = Flux.just(
                new StreamEvent.ThinkingDelta("thinking..."),
                new StreamEvent.ContentDelta("answer"),
                new StreamEvent.FinishEvent(
                        FinishReason.STOP, null));

        StepVerifier.create(pipeline.wrapStream(stream))
                .expectNext(new StreamEvent.ContentDelta("answer"))
                .expectNext(new StreamEvent.FinishEvent(
                        FinishReason.STOP, null))
                .verifyComplete();
    }

    @Test
    void wrapStreamPerChunkExceptionPassesThrough() {
        PipelineStage throwingStage = new PipelineStage() {
            @Override
            public int priority() { return 5; }

            @Override
            public ChatCompletionRequest preDispatch(
                    ChatCompletionRequest request, ProviderRoute route) {
                return request;
            }

            @Override
            public Optional<StreamEvent> perChunk(StreamEvent event) {
                throw new RuntimeException("perChunk failed");
            }
        };

        PromptPipeline pipeline = new PromptPipeline(
                List.of(throwingStage));
        Flux<StreamEvent> stream = Flux.just(
                new StreamEvent.ContentDelta("Hello"),
                new StreamEvent.FinishEvent(
                        FinishReason.STOP, null));

        StepVerifier.create(pipeline.wrapStream(stream))
                .expectNext(new StreamEvent.ContentDelta("Hello"))
                .expectNext(new StreamEvent.FinishEvent(
                        FinishReason.STOP, null))
                .verifyComplete();
    }

    @Test
    void wrapStreamFilteredEventNotSeenByLaterStages() {
        List<String> stagesSeen = new ArrayList<>();

        PipelineStage filterStage = new PipelineStage() {
            @Override
            public int priority() { return 5; }

            @Override
            public ChatCompletionRequest preDispatch(
                    ChatCompletionRequest request, ProviderRoute route) {
                return request;
            }

            @Override
            public Optional<StreamEvent> perChunk(StreamEvent event) {
                if (event instanceof StreamEvent.ThinkingDelta) {
                    return Optional.empty();
                }
                return Optional.of(event);
            }
        };

        PipelineStage observerStage = new PipelineStage() {
            @Override
            public int priority() { return 10; }

            @Override
            public ChatCompletionRequest preDispatch(
                    ChatCompletionRequest request, ProviderRoute route) {
                return request;
            }

            @Override
            public Optional<StreamEvent> perChunk(StreamEvent event) {
                stagesSeen.add(event.getClass().getSimpleName());
                return Optional.of(event);
            }
        };

        PromptPipeline pipeline = new PromptPipeline(
                List.of(filterStage, observerStage));
        Flux<StreamEvent> stream = Flux.just(
                new StreamEvent.ThinkingDelta("think"),
                new StreamEvent.ContentDelta("answer"),
                new StreamEvent.FinishEvent(
                        FinishReason.STOP, null));

        StepVerifier.create(pipeline.wrapStream(stream))
                .expectNext(new StreamEvent.ContentDelta("answer"))
                .expectNext(new StreamEvent.FinishEvent(
                        FinishReason.STOP, null))
                .verifyComplete();

        assertThat(stagesSeen).containsExactly(
                "ContentDelta", "FinishEvent");
    }

    @Test
    void defaultPerChunkPassesThrough() {
        PipelineStage stage = new PipelineStage() {
            @Override
            public int priority() { return 10; }

            @Override
            public ChatCompletionRequest preDispatch(
                    ChatCompletionRequest request, ProviderRoute route) {
                return request;
            }
        };

        PromptPipeline pipeline = new PromptPipeline(List.of(stage));
        Flux<StreamEvent> stream = Flux.just(
                new StreamEvent.ContentDelta("Hello"),
                new StreamEvent.FinishEvent(
                        FinishReason.STOP, null));

        StepVerifier.create(pipeline.wrapStream(stream))
                .expectNext(new StreamEvent.ContentDelta("Hello"))
                .expectNext(new StreamEvent.FinishEvent(
                        FinishReason.STOP, null))
                .verifyComplete();
    }

    @Test
    void wrapStreamRequiredStagePerChunkExceptionAbortsStream() {
        PipelineStage requiredThrowingStage = new PipelineStage() {
            @Override
            public int priority() { return 5; }

            @Override
            public boolean required() { return true; }

            @Override
            public ChatCompletionRequest preDispatch(
                    ChatCompletionRequest request, ProviderRoute route) {
                return request;
            }

            @Override
            public Optional<StreamEvent> perChunk(StreamEvent event) {
                throw new RuntimeException("required perChunk failed");
            }
        };

        PromptPipeline pipeline = new PromptPipeline(
                List.of(requiredThrowingStage));
        Flux<StreamEvent> stream = Flux.just(
                new StreamEvent.ContentDelta("Hello"),
                new StreamEvent.ContentDelta("World"),
                new StreamEvent.FinishEvent(
                        FinishReason.STOP, null));

        StepVerifier.create(pipeline.wrapStream(stream))
                .expectNextMatches(event ->
                        event instanceof StreamEvent.FinishEvent fe
                                && fe.reason() == FinishReason.ERROR
                                && fe.errorDetail().contains("Required pipeline stage failed"))
                .verifyComplete();
    }

    @Test
    void wrapStreamRequiredStageErrorSuppressesSubsequentEvents() {
        PipelineStage requiredThrowingOnSecond = new PipelineStage() {
            private int callCount = 0;

            @Override
            public int priority() { return 5; }

            @Override
            public boolean required() { return true; }

            @Override
            public ChatCompletionRequest preDispatch(
                    ChatCompletionRequest request, ProviderRoute route) {
                return request;
            }

            @Override
            public Optional<StreamEvent> perChunk(StreamEvent event) {
                callCount++;
                if (callCount >= 2) {
                    throw new RuntimeException("fail on second event");
                }
                return Optional.of(event);
            }
        };

        PromptPipeline pipeline = new PromptPipeline(
                List.of(requiredThrowingOnSecond));
        Flux<StreamEvent> stream = Flux.just(
                new StreamEvent.ContentDelta("First"),
                new StreamEvent.ContentDelta("Second"),
                new StreamEvent.ContentDelta("Third"),
                new StreamEvent.FinishEvent(
                        FinishReason.STOP, null));

        StepVerifier.create(pipeline.wrapStream(stream))
                .expectNext(new StreamEvent.ContentDelta("First"))
                .expectNextMatches(event ->
                        event instanceof StreamEvent.FinishEvent fe
                                && fe.reason() == FinishReason.ERROR)
                .verifyComplete();
    }

    @Test
    void preDispatchRequiredStageExceptionThrowsIllegalState() {
        PipelineStage failing = new PipelineStage() {
            @Override
            public int priority() { return 1; }

            @Override
            public boolean required() { return true; }

            @Override
            public ChatCompletionRequest preDispatch(
                    ChatCompletionRequest request, ProviderRoute route) {
                throw new RuntimeException("boom");
            }
        };

        PromptPipeline pipeline = new PromptPipeline(List.of(failing));
        assertThatThrownBy(() ->
                pipeline.applyPreDispatch(minimalRequest("m"), testRoute()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Required pipeline stage failed");
    }

    @Test
    void preDispatchRequiredStageNullThrowsIllegalState() {
        PipelineStage nullStage = new PipelineStage() {
            @Override
            public int priority() { return 1; }

            @Override
            public boolean required() { return true; }

            @Override
            public ChatCompletionRequest preDispatch(
                    ChatCompletionRequest request, ProviderRoute route) {
                return null;
            }
        };

        PromptPipeline pipeline = new PromptPipeline(List.of(nullStage));
        assertThatThrownBy(() ->
                pipeline.applyPreDispatch(minimalRequest("m"), testRoute()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("returned null");
    }

    @Test
    void validateFinalRequestRequiredStageExceptionWrapsInIllegalState() {
        PipelineStage failing = new PipelineStage() {
            @Override
            public int priority() { return 1; }

            @Override
            public boolean required() { return true; }

            @Override
            public ChatCompletionRequest preDispatch(
                    ChatCompletionRequest request, ProviderRoute route) {
                return request;
            }

            @Override
            public ChatCompletionRequest beforeModelDispatch(
                    ChatCompletionRequest request, ProviderRoute route) {
                throw new NullPointerException("unexpected null");
            }
        };

        PromptPipeline pipeline = new PromptPipeline(List.of(failing));
        assertThatThrownBy(() ->
                pipeline.validateFinalRequest(
                        minimalRequest("m"), testRoute()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Required validation stage failed");
    }

    @Test
    void validateFinalRequestRequiredStageNullThrows() {
        PipelineStage nullStage = new PipelineStage() {
            @Override
            public int priority() { return 1; }

            @Override
            public boolean required() { return true; }

            @Override
            public ChatCompletionRequest preDispatch(
                    ChatCompletionRequest request, ProviderRoute route) {
                return request;
            }

            @Override
            public ChatCompletionRequest beforeModelDispatch(
                    ChatCompletionRequest request, ProviderRoute route) {
                return null;
            }
        };

        PromptPipeline pipeline = new PromptPipeline(List.of(nullStage));
        assertThatThrownBy(() ->
                pipeline.validateFinalRequest(
                        minimalRequest("m"), testRoute()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Required validation returned null");
    }

    @Test
    void validateFinalRequestRunsOptionalStages() {
        PipelineStage optional = new PipelineStage() {
            @Override
            public int priority() { return 1; }

            @Override
            public ChatCompletionRequest preDispatch(
                    ChatCompletionRequest request, ProviderRoute route) {
                return request;
            }

            @Override
            public ChatCompletionRequest beforeModelDispatch(
                    ChatCompletionRequest request, ProviderRoute route) {
                return new ChatCompletionRequest(
                        "validated-by-optional",
                        request.messages(), request.streaming(),
                        request.samplingParameters(), request.maxOutputTokens(),
                        request.tools(), request.responseFormat(),
                        request.thinkingBudget(), request.routingHints(),
                        request.metadata(), request.auxiliaryFields());
            }
        };

        PromptPipeline pipeline = new PromptPipeline(List.of(optional));
        ChatCompletionRequest result = pipeline.validateFinalRequest(
                minimalRequest("m"), testRoute());
        assertThat(result.modelIdentifier()).isEqualTo("validated-by-optional");
    }

    @Test
    void validateFinalRequestOptionalExceptionSkipsStage() {
        PipelineStage throwingOptional = new PipelineStage() {
            @Override
            public int priority() { return 1; }

            @Override
            public ChatCompletionRequest preDispatch(
                    ChatCompletionRequest request, ProviderRoute route) {
                return request;
            }

            @Override
            public ChatCompletionRequest beforeModelDispatch(
                    ChatCompletionRequest request, ProviderRoute route) {
                throw new RuntimeException("optional validation failed");
            }
        };

        PipelineStage normalRequired = new PipelineStage() {
            @Override
            public int priority() { return 10; }

            @Override
            public StageCategory category() { return StageCategory.REQUIRED; }

            @Override
            public ChatCompletionRequest preDispatch(
                    ChatCompletionRequest request, ProviderRoute route) {
                return request;
            }

            @Override
            public ChatCompletionRequest beforeModelDispatch(
                    ChatCompletionRequest request, ProviderRoute route) {
                return new ChatCompletionRequest(
                        "after-optional-failure",
                        request.messages(), request.streaming(),
                        request.samplingParameters(), request.maxOutputTokens(),
                        request.tools(), request.responseFormat(),
                        request.thinkingBudget(), request.routingHints(),
                        request.metadata(), request.auxiliaryFields());
            }
        };

        PromptPipeline pipeline = new PromptPipeline(
                List.of(throwingOptional, normalRequired));
        ChatCompletionRequest result = pipeline.validateFinalRequest(
                minimalRequest("m"), testRoute());
        assertThat(result.modelIdentifier()).isEqualTo("after-optional-failure");
    }

    @Test
    void validateFinalRequestOptionalNullSkipsStage() {
        PipelineStage nullOptional = new PipelineStage() {
            @Override
            public int priority() { return 1; }

            @Override
            public ChatCompletionRequest preDispatch(
                    ChatCompletionRequest request, ProviderRoute route) {
                return request;
            }

            @Override
            public ChatCompletionRequest beforeModelDispatch(
                    ChatCompletionRequest request, ProviderRoute route) {
                return null;
            }
        };

        PromptPipeline pipeline = new PromptPipeline(List.of(nullOptional));
        ChatCompletionRequest result = pipeline.validateFinalRequest(
                minimalRequest("m"), testRoute());
        assertThat(result).isNotNull();
    }

    @Test
    void wrapStreamRequiredStageReturnsEmptyAbortsStream() {
        PipelineStage filterStage = new PipelineStage() {
            @Override
            public int priority() { return 5; }

            @Override
            public boolean required() { return true; }

            @Override
            public ChatCompletionRequest preDispatch(
                    ChatCompletionRequest request, ProviderRoute route) {
                return request;
            }

            @Override
            public Optional<StreamEvent> perChunk(StreamEvent event) {
                return Optional.empty();
            }
        };

        PromptPipeline pipeline = new PromptPipeline(
                List.of(filterStage));
        Flux<StreamEvent> stream = Flux.just(
                new StreamEvent.ContentDelta("data"),
                new StreamEvent.FinishEvent(
                        FinishReason.STOP, null));

        StepVerifier.create(pipeline.wrapStream(stream))
                .verifyComplete();
    }

    // --- StageCategory.SAFETY tests ---

    @Test
    void safetyStageBlockingPerChunkAbortsStreamWithError() {
        PipelineStage safetyFilter = new PipelineStage() {
            private int callCount = 0;

            @Override
            public int priority() { return 1; }

            @Override
            public StageCategory category() { return StageCategory.SAFETY; }

            @Override
            public ChatCompletionRequest preDispatch(
                    ChatCompletionRequest request, ProviderRoute route) {
                return request;
            }

            @Override
            public Optional<StreamEvent> perChunk(StreamEvent event) {
                callCount++;
                if (callCount >= 2) {
                    return Optional.empty(); // block second chunk
                }
                return Optional.of(event);
            }
        };

        PromptPipeline pipeline = new PromptPipeline(List.of(safetyFilter));
        Flux<StreamEvent> stream = Flux.just(
                new StreamEvent.ContentDelta("Safe"),
                new StreamEvent.ContentDelta("Blocked"),
                new StreamEvent.ContentDelta("Never"));

        StepVerifier.create(pipeline.wrapStream(stream))
                .expectNext(new StreamEvent.ContentDelta("Safe"))
                .expectNextMatches(event ->
                        event instanceof StreamEvent.FinishEvent fe
                                && fe.reason() == FinishReason.ERROR
                                && fe.errorDetail().contains("Content blocked by safety policy"))
                .verifyComplete();
    }

    @Test
    void safetyStageExceptionAbortsStreamLikeRequired() {
        PipelineStage safetyStage = new PipelineStage() {
            @Override
            public int priority() { return 1; }

            @Override
            public StageCategory category() { return StageCategory.SAFETY; }

            @Override
            public ChatCompletionRequest preDispatch(
                    ChatCompletionRequest request, ProviderRoute route) {
                return request;
            }

            @Override
            public Optional<StreamEvent> perChunk(StreamEvent event) {
                throw new RuntimeException("safety check error");
            }
        };

        PromptPipeline pipeline = new PromptPipeline(List.of(safetyStage));
        Flux<StreamEvent> stream = Flux.just(
                new StreamEvent.ContentDelta("Hello"));

        StepVerifier.create(pipeline.wrapStream(stream))
                .expectNextMatches(event ->
                        event instanceof StreamEvent.FinishEvent fe
                                && fe.reason() == FinishReason.ERROR
                                && fe.errorDetail().contains("Required pipeline stage failed"))
                .verifyComplete();
    }

    @Test
    void safetyStagePreDispatchFailureThrows() {
        PipelineStage safetyStage = new PipelineStage() {
            @Override
            public int priority() { return 1; }

            @Override
            public StageCategory category() { return StageCategory.SAFETY; }

            @Override
            public ChatCompletionRequest preDispatch(
                    ChatCompletionRequest request, ProviderRoute route) {
                throw new RuntimeException("safety pre-dispatch failure");
            }
        };

        PromptPipeline pipeline = new PromptPipeline(List.of(safetyStage));
        assertThatThrownBy(() ->
                pipeline.applyPreDispatch(minimalRequest("m"), testRoute()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Required pipeline stage failed");
    }

    @Test
    void safetyStagePreDispatchNullThrows() {
        PipelineStage safetyStage = new PipelineStage() {
            @Override
            public int priority() { return 1; }

            @Override
            public StageCategory category() { return StageCategory.SAFETY; }

            @Override
            public ChatCompletionRequest preDispatch(
                    ChatCompletionRequest request, ProviderRoute route) {
                return null;
            }
        };

        PromptPipeline pipeline = new PromptPipeline(List.of(safetyStage));
        assertThatThrownBy(() ->
                pipeline.applyPreDispatch(minimalRequest("m"), testRoute()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("returned null");
    }

    @Test
    void safetyStageBlockSuppressesAllSubsequentEvents() {
        PipelineStage safetyBlock = new PipelineStage() {
            @Override
            public int priority() { return 1; }

            @Override
            public StageCategory category() { return StageCategory.SAFETY; }

            @Override
            public ChatCompletionRequest preDispatch(
                    ChatCompletionRequest request, ProviderRoute route) {
                return request;
            }

            @Override
            public Optional<StreamEvent> perChunk(StreamEvent event) {
                return Optional.empty();
            }
        };

        PromptPipeline pipeline = new PromptPipeline(List.of(safetyBlock));
        Flux<StreamEvent> stream = Flux.just(
                new StreamEvent.ContentDelta("First"),
                new StreamEvent.ContentDelta("Second"),
                new StreamEvent.FinishEvent(FinishReason.STOP, null));

        StepVerifier.create(pipeline.wrapStream(stream))
                .expectNextMatches(event ->
                        event instanceof StreamEvent.FinishEvent fe
                                && fe.reason() == FinishReason.ERROR)
                .verifyComplete();
    }

    @Test
    void safetyStagePassesValidatesFinalRequest() {
        PipelineStage safetyStage = new PipelineStage() {
            @Override
            public int priority() { return 1; }

            @Override
            public StageCategory category() { return StageCategory.SAFETY; }

            @Override
            public ChatCompletionRequest preDispatch(
                    ChatCompletionRequest request, ProviderRoute route) {
                return request;
            }

            @Override
            public ChatCompletionRequest beforeModelDispatch(
                    ChatCompletionRequest request, ProviderRoute route) {
                throw new RuntimeException("safety validation failed");
            }
        };

        PromptPipeline pipeline = new PromptPipeline(List.of(safetyStage));
        assertThatThrownBy(() ->
                pipeline.validateFinalRequest(minimalRequest("m"), testRoute()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Required validation stage failed");
    }

    @Test
    void categoryBackwardCompatibleWithRequired() {
        PipelineStage legacyRequired = new PipelineStage() {
            @Override
            public int priority() { return 1; }

            @SuppressWarnings("deprecation")
            @Override
            public boolean required() { return true; }

            @Override
            public ChatCompletionRequest preDispatch(
                    ChatCompletionRequest request, ProviderRoute route) {
                throw new RuntimeException("legacy failure");
            }
        };

        assertThat(legacyRequired.category()).isEqualTo(StageCategory.REQUIRED);

        PromptPipeline pipeline = new PromptPipeline(List.of(legacyRequired));
        assertThatThrownBy(() ->
                pipeline.applyPreDispatch(minimalRequest("m"), testRoute()))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void transformStageContinuesOnFailure() {
        PipelineStage transformStage = new PipelineStage() {
            @Override
            public int priority() { return 1; }

            @Override
            public StageCategory category() { return StageCategory.TRANSFORM; }

            @Override
            public ChatCompletionRequest preDispatch(
                    ChatCompletionRequest request, ProviderRoute route) {
                throw new RuntimeException("transform error");
            }
        };

        PipelineStage normalStage = new PipelineStage() {
            @Override
            public int priority() { return 10; }

            @Override
            public ChatCompletionRequest preDispatch(
                    ChatCompletionRequest request, ProviderRoute route) {
                return new ChatCompletionRequest(
                        "after-transform",
                        request.messages(), request.streaming(),
                        request.samplingParameters(), request.maxOutputTokens(),
                        request.tools(), request.responseFormat(),
                        request.thinkingBudget(), request.routingHints(),
                        request.metadata(), request.auxiliaryFields());
            }
        };

        PromptPipeline pipeline = new PromptPipeline(
                List.of(transformStage, normalStage));
        ChatCompletionRequest result =
                pipeline.applyPreDispatch(minimalRequest("m"), testRoute());

        assertThat(result.modelIdentifier()).isEqualTo("after-transform");
    }

    private static ChatCompletionRequest minimalRequest(String model) {
        return new ChatCompletionRequest(
                model,
                List.of(new MessageEntry(
                        LlmRole.USER, "Hello", null, null)),
                true, null, null, null, null, null,
                null, null, null);
    }

    @Test
    void safetyAbortCancelsUpstreamSubscription() {
        // Verifies that the abort signal actually cancels the upstream source,
        // which is critical for closing the HTTP connection to the LLM provider.
        java.util.concurrent.atomic.AtomicBoolean upstreamCancelled =
                new java.util.concurrent.atomic.AtomicBoolean(false);

        PipelineStage safetyFilter = new PipelineStage() {
            @Override
            public int priority() { return 1; }

            @Override
            public StageCategory category() { return StageCategory.SAFETY; }

            @Override
            public ChatCompletionRequest preDispatch(
                    ChatCompletionRequest request, ProviderRoute route) {
                return request;
            }

            @Override
            public Optional<StreamEvent> perChunk(StreamEvent event) {
                return Optional.empty(); // block all
            }
        };

        PromptPipeline pipeline = new PromptPipeline(List.of(safetyFilter));

        // Simulate an infinite upstream (like an SSE connection to LLM provider)
        Flux<StreamEvent> infiniteStream = Flux.<StreamEvent>generate(sink ->
                        sink.next(new StreamEvent.ContentDelta("chunk")))
                .doOnCancel(() -> upstreamCancelled.set(true));

        StepVerifier.create(pipeline.wrapStream(infiniteStream))
                .expectNextMatches(event ->
                        event instanceof StreamEvent.FinishEvent fe
                                && fe.reason() == FinishReason.ERROR)
                .verifyComplete();

        assertThat(upstreamCancelled.get())
                .as("Upstream subscription should be cancelled when safety stage aborts")
                .isTrue();
    }

    @Test
    void requiredCategoryStageExceptionBlocksValidateFinalRequest() {
        PipelineStage failClosedStage = new PipelineStage() {
            @Override
            public int priority() { return 11; }

            @Override
            public StageCategory category() { return StageCategory.REQUIRED; }

            @Override
            public ChatCompletionRequest preDispatch(
                    ChatCompletionRequest request, ProviderRoute route) {
                return request;
            }

            @Override
            public ChatCompletionRequest beforeModelDispatch(
                    ChatCompletionRequest request, ProviderRoute route) {
                throw new RuntimeException("policy lookup failed");
            }
        };

        PipelineStage downstream = new PipelineStage() {
            @Override
            public int priority() { return 20; }

            @Override
            public ChatCompletionRequest preDispatch(
                    ChatCompletionRequest request, ProviderRoute route) {
                return request;
            }

            @Override
            public ChatCompletionRequest beforeModelDispatch(
                    ChatCompletionRequest request, ProviderRoute route) {
                return new ChatCompletionRequest(
                        "should-not-reach",
                        request.messages(), request.streaming(),
                        request.samplingParameters(), request.maxOutputTokens(),
                        request.tools(), request.responseFormat(),
                        request.thinkingBudget(), request.routingHints(),
                        request.metadata(), request.auxiliaryFields());
            }
        };

        PromptPipeline pipeline = new PromptPipeline(
                List.of(failClosedStage, downstream));
        assertThatThrownBy(() ->
                pipeline.validateFinalRequest(minimalRequest("m"), testRoute()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Required validation stage failed");
    }

    private static ProviderRoute testRoute() {
        return new ProviderRoute(
                new ProviderConnection(
                        ProviderType.OPENAI_COMPATIBLE, 0,
                        "https://api.openai.com", "sk-test",
                        AuthStrategy.BEARER_TOKEN, true,
                        null, null, null, null),
                "test-tenant", "corr-123");
    }
}
