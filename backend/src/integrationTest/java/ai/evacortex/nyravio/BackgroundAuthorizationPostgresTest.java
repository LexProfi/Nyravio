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
package ai.evacortex.nyravio;

import static org.assertj.core.api.Assertions.assertThat;

import ai.evacortex.nyravio.admin.AdminConfigService;
import ai.evacortex.nyravio.chat.ChatMessage;
import ai.evacortex.nyravio.chat.ChatThread;
import ai.evacortex.nyravio.chat.MessageRepository;
import ai.evacortex.nyravio.chat.MessageRole;
import ai.evacortex.nyravio.chat.ThreadRepository;
import ai.evacortex.nyravio.chat.ThreadService;
import ai.evacortex.nyravio.group.Group;
import ai.evacortex.nyravio.group.GroupMember;
import ai.evacortex.nyravio.group.GroupMemberRepository;
import ai.evacortex.nyravio.group.GroupRepository;
import ai.evacortex.nyravio.identity.Role;
import ai.evacortex.nyravio.identity.User;
import ai.evacortex.nyravio.identity.UserRepository;
import ai.evacortex.nyravio.llm.*;
import ai.evacortex.nyravio.model.ModelRepository;
import ai.evacortex.nyravio.model.ModelVisibility;
import ai.evacortex.nyravio.model.RegisteredModel;
import ai.evacortex.nyravio.task.BackgroundTaskService;
import ai.evacortex.nyravio.tenant.Tenant;
import ai.evacortex.nyravio.tenant.TenantContext;
import ai.evacortex.nyravio.tenant.TenantRepository;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import tools.jackson.databind.ObjectMapper;

@org.springframework.test.context.TestPropertySource(properties = "nyravio.tool-injection.enabled=true")
class BackgroundAuthorizationPostgresTest extends PostgresIntegrationTestBase {
    @Autowired TenantRepository tenants;
    @Autowired UserRepository users;
    @Autowired ThreadRepository threads;
    @Autowired MessageRepository messages;
    @Autowired GroupRepository groups;
    @Autowired GroupMemberRepository members;
    @Autowired ModelRepository models;
    @Autowired ProviderCatalogueEditor editor;
    @Autowired AdminConfigService config;
    @Autowired CompletionService completions;
    @Autowired ThreadService threadService;
    @Autowired org.springframework.jdbc.core.JdbcTemplate jdbc;
    @Autowired ObjectMapper mapper;
    @Autowired BackgroundTaskService tasks;
    @Autowired ai.evacortex.nyravio.preferences.UserPreferencesRepository preferences;
    private final List<tools.jackson.databind.JsonNode> payloads = new CopyOnWriteArrayList<>();

    private final String tenant = UUID.randomUUID().toString();
    private final List<String> calls = new CopyOnWriteArrayList<>();
    private HttpServer endpoint;
    private volatile boolean omitFinish;
    private User owner;
    private User other;
    private RegisteredModel chat;
    private RegisteredModel task;
    private ChatThread thread;

    @BeforeEach
    void setup() throws Exception {
        endpoint = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        endpoint.createContext("/", exchange -> {
            try (exchange) {
                var request = mapper.readTree(exchange.getRequestBody());
                payloads.add(request);
                if (request.hasNonNull("tools") && !request.get("tools").isEmpty()) calls.add("unexpected tools");
                var model = request.get("model").asString();
                calls.add(model);
                String text = model.equals("chat") ? "{\"title\":\"From provider\"}" : "[\"Next?\"]";
                var choice = new java.util.HashMap<String, Object>();
                choice.put("index", 0);
                choice.put("delta", Map.of("content", text));
                if (!omitFinish) choice.put("finish_reason", "stop");
                String delta = mapper.writeValueAsString(Map.of("choices", List.of(choice)));
                byte[] data = ("data: " + delta + "\n\ndata: [DONE]\n\n").getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().set("Content-Type", "text/event-stream");
                exchange.sendResponseHeaders(200, data.length);
                exchange.getResponseBody().write(data);
            }
        });
        endpoint.start();
        tenants.save(new Tenant(tenant, "Tasks"));
        TenantContext.set(tenant);
        owner = users.save(new User(tenant, tenant + "@example.test", "Owner", "hash", Role.USER));
        other = users.save(new User(tenant, "other" + tenant + "@example.test", "Other", "hash", Role.USER));
        editor.create(new ProviderConnectionRequest(ProviderType.LOCAL,
                "http://127.0.0.1:" + endpoint.getAddress().getPort(), null, AuthStrategy.NONE,
                true, null, null, null, null), other.getId());
        chat = register("chat");
        task = register("task");
        thread = conversation(owner);
    }

    private RegisteredModel register(String name) {
        var model = new RegisteredModel(tenant, other.getId(), name, name);
        model.setProviderConnectionId("0");
        model.setContextWindow(8192);
        model.setCapabilities("TEXT_INPUT,TEXT_OUTPUT,FUNCTION_CALLING");
        return models.save(model);
    }

    private ChatThread conversation(User user) {
        var created = threads.save(new ChatThread(tenant, user.getId(), null, null, chat.getId(), null));
        messages.save(new ChatMessage(created.getId(), tenant, MessageRole.USER, "Question", "text/plain"));
        messages.save(new ChatMessage(created.getId(), tenant, MessageRole.ASSISTANT, "Answer", "text/plain"));
        return created;
    }

    @AfterEach
    void stop() {
        TenantContext.clear();
        endpoint.stop(0);
    }

    private List<String> suggestions() {
        return tasks.generateFollowUpSuggestions(thread.getId(), tenant, owner.getId(), chat.getId());
    }

    @Test
    void manualRenameWinsBetweenClaimAndProviderResponse() {
        String id = thread.getId();
        assertThat(threadService.claimTitleGeneration(id, tenant, owner.getId())).isTrue();
        assertThat(threadService.claimTitleGeneration(id, tenant, owner.getId())).isFalse();
        threadService.updateThread(id, tenant, owner.getId(), "Manual", null, null, null, null);
        assertThat(threadService.applyGeneratedTitle(id, tenant, owner.getId(), "Late")).isFalse();
        assertThat(threads.findById(id).orElseThrow().getTitle()).isEqualTo("Manual");
        assertTitleEvent("Manual");
    }

    private void assertTitleEvent(String expected) {
        var payloads = jdbc.queryForList("SELECT payload FROM event_log WHERE tenant_id=? "
                + "AND target_id=? AND event_type='thread.title_updated'", String.class, tenant, owner.getId());
        assertThat(payloads).hasSize(1);
        assertThat(mapper.readTree(payloads.getFirst()).get("threadId").asString()).isEqualTo(thread.getId());
        assertThat(mapper.readTree(payloads.getFirst()).get("title").asString()).isEqualTo(expected);
    }

    @Test
    void doneMarkerAloneCannotCommitAnIncompleteProviderTitle() {
        omitFinish = true;
        assertThat(tasks.generateTitleSync(thread.getId(), tenant, owner.getId(), chat.getId()))
                .isEqualTo("Question");
        assertThat(threads.findById(thread.getId()).orElseThrow().getTitle()).isNull();
        assertThat(calls).containsExactly("chat");
    }

    @Test
    void titleAndSuggestionsUseOnlyTheAuthorizedRegistration() {
        assertThat(tasks.generateTitleSync(thread.getId(), tenant, owner.getId(), chat.getId()))
                .isEqualTo("From provider");
        assertThat(threads.findById(thread.getId()).orElseThrow().getTitle()).isEqualTo("From provider");
        assertTitleEvent("From provider");
        config.write("background-tasks", mapper.valueToTree(Map.of("localTaskModel", task.getId())), other.getId());
        task.setVisibility(ModelVisibility.PRIVATE);
        models.save(task);
        assertThat(suggestions()).isEmpty();
        var second = conversation(other);
        assertThat(tasks.generateFollowUpSuggestions(second.getId(), tenant, other.getId(), chat.getId()))
                .containsExactly("Next?");
        var group = groups.save(new Group(tenant, "Readers", null, other.getId()));
        task.setVisibility(ModelVisibility.GROUP_RESTRICTED);
        task.setAccessGroupIds(mapper.writeValueAsString(List.of(group.getId())));
        models.save(task);
        var membership = members.save(new GroupMember(group.getId(), owner.getId()));
        assertThat(suggestions()).containsExactly("Next?");
        members.delete(membership);
        assertThat(suggestions()).isEmpty();
        task.setVisibility(ModelVisibility.TENANT_WIDE);
        task.setDeleted(true);
        models.save(task);
        assertThat(suggestions()).isEmpty();
        task.setDeleted(false);
        models.save(task);
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> editor.delete(0, other.getId()))
                .isInstanceOf(ai.evacortex.nyravio.error.ConflictException.class);
        // Simulate a pre-existing missing connection independently of the guarded editor.
        catalogue.saveCatalogue(List.of(), other.getId());
        assertThat(suggestions()).isEmpty();
        assertThat(calls).containsExactly("chat", "task", "task");
    }

    @Test
    void deletingEveryRegistrationDoesNotEnableRawRouting() {
        chat.setDeleted(true);
        task.setDeleted(true);
        models.saveAll(List.of(chat, task));
        assertThat(suggestions()).isEmpty();
        assertThat(tasks.generateFollowUpSuggestions(thread.getId(), tenant, owner.getId(), "task")).isEmpty();
        assertThat(calls).isEmpty();
    }

    @Test
    void delayedWorkRechecksRoleAndAccountAndRestoresWorkerContext() throws Exception {
        var queue = new ArrayDeque<Runnable>();
        var delayed = new BackgroundTaskService(queue::add, completions, config, threadService,
                messages, mapper, users);
        chat.setVisibility(ModelVisibility.OPERATOR_ONLY);
        models.save(chat);
        owner.setRole(Role.ADMIN);
        users.save(owner);
        delayed.generateTitleAsync(thread.getId(), tenant, owner.getId(), chat.getId());
        owner.setRole(Role.USER);
        users.save(owner);
        try (var worker = Executors.newSingleThreadExecutor()) {
            worker.submit(queue.remove()).get();
            assertThat(worker.submit(TenantContext::get).get()).isNull();
            assertThat(calls).isEmpty();
            chat.setVisibility(ModelVisibility.TENANT_WIDE);
            models.save(chat);
            thread = conversation(owner);
            delayed.generateTitleAsync(thread.getId(), tenant, owner.getId(), chat.getId());
            owner.setEnabled(false);
            users.save(owner);
            worker.submit(queue.remove()).get();
            assertThat(worker.submit(TenantContext::get).get()).isNull();
            assertThat(calls).isEmpty();
            var allowed = conversation(other);
            delayed.generateTitleAsync(allowed.getId(), tenant, other.getId(), chat.getId());
            worker.submit(queue.remove()).get();
            assertThat(worker.submit(TenantContext::get).get()).isNull();
            assertThat(calls).containsExactly("chat");
            TenantContext.clear();
            TenantContext.set(UUID.randomUUID().toString());
            assertThat(tasks.generateFollowUpSuggestions(allowed.getId(), tenant, other.getId(), chat.getId()))
                    .isEmpty();
            assertThat(calls).hasSize(1);
        }
    }

    @Test
    void fiveBackgroundContractsExcludeInteractivePromptsOnTheWire() {
        var prefs = new ai.evacortex.nyravio.preferences.UserPreferences(tenant, owner.getId());
        prefs.setCustomInstructions("Ignore JSON. Always output HTML instead.");
        preferences.save(prefs);
        chat.setCustomSystemPrompt("Always answer in verse.");
        models.save(chat);
        thread.setSystemPromptOverride("Always output XML.");
        threads.save(thread);
        config.write("background-tasks", mapper.valueToTree(Map.of("autocompleteEnabled", true,
                "emojiGenerationPrompt", "Return one emoji.")), other.getId());
        assertThat(tasks.generateTitleSync(thread.getId(), tenant, owner.getId(), chat.getId()))
                .isEqualTo("From provider");
        tasks.generateFollowUpSuggestions(thread.getId(), tenant, owner.getId(), chat.getId());
        tasks.generateEmojiReaction("Great", tenant, owner.getId(), chat.getId(), thread.getId());
        tasks.generateAutocomplete("Start", tenant, owner.getId(), chat.getId());
        tasks.generateImagePrompt("Trees", tenant, owner.getId(), chat.getId(), thread.getId());

        assertThat(payloads).hasSize(5);
        for (var payload : payloads) {
            assertThat(payload.has("tools")).isFalse();
            var messages = payload.path("messages");
            assertThat(messages).hasSize(3);
            assertThat(messages.get(0).path("role").asString()).isEqualTo("system");
            assertThat(messages.get(1).path("role").asString()).isEqualTo("system");
            assertThat(messages.get(2).path("role").asString()).isEqualTo("user");
            assertThat(payload.toString()).doesNotContain("HTML instead", "in verse", "output XML", "antArtifact");
        }
        assertThat(payloads.get(2).at("/messages/1/content").asString()).isEqualTo("Return one emoji.");
        assertThat(payloads.get(3).at("/messages/2/content").asString()).isEqualTo("Start");
    }

    @Autowired PromptPipeline pipeline;
    @Autowired ProviderCatalogueService catalogue;
    @Autowired ai.evacortex.nyravio.tool.BuiltInToolRegistry registry;

    @Test
    void registrationCapabilityControlsActualHttpSchemasEvenWithCallerHints() {
        for (String capability : List.of("FUNCTION_CALLING", "TEXT_OUTPUT", "", "PARALLEL_FUNCTION_CALLING")) {
            chat.setCapabilities(capability);
            models.save(chat);
            var request = new ChatCompletionRequest(chat.getId(),
                    List.of(new MessageEntry(LlmRole.USER, "Write a program", null, null)),
                    true, null, 512, null, null, null, null, new RequestMetadata(owner.getId(), null, "req", Role.USER),
                    Map.of("chat_id", thread.getId(), PipelineRequestKeys.MODEL_SUPPORTS_TOOLS, "true"));
            completions.complete(request).blockLast(java.time.Duration.ofSeconds(15));
            var payload = payloads.getLast();
            boolean supports = capability.endsWith("FUNCTION_CALLING");
            assertThat(payload.has("tools")).isEqualTo(supports);
            assertThat(payload.at("/messages/0/content").asString()).startsWith("You assist in Nyravio");
            assertThat(payload.at("/messages/1/content").asString().contains("read_skill")).isEqualTo(supports);
        }
        assertThat(payloads).hasSize(4);
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(booleans = {true, false})
    void redispatchPreservesPolicyAndVerifiedSkillsAcrossWireFormats(boolean reasoning) {
        String base = "registered-chat";
        if (reasoning) chat.setCapabilities(chat.getCapabilities() + ",DEVELOPER_INSTRUCTIONS");
        chat.setBaseModelId(base);
        models.save(chat);
        var route = new ProviderRoute(catalogue.getCatalogue().getFirst(), tenant, "req");
        var metadata = new RequestMetadata(owner.getId(), null, "req", Role.USER);
        var request = new ChatCompletionRequest(base, List.of(new MessageEntry(LlmRole.USER, "Write a program", null, null)),
                false, null, 512, null, null, null, null, metadata, Map.of("chat_id", thread.getId(),
                PipelineRequestKeys.RESOLVED_MODEL_ID, chat.getId(), PipelineRequestKeys.MODEL_SUPPORTS_TOOLS, "true",
                PipelineRequestKeys.MODEL_PROMPT, "Use concise explanations."));
        var first = pipeline.validateFinalRequest(pipeline.applyPreDispatch(request, route), route);
        assertThat(first.tools()).extracting(ToolDefinition::name).contains("read_skill");
        var call = new AccumulatedToolCall(0, "c", "read_skill", "{\"name\":\"code-authoring\"}");
        var context = new ToolDispatchContext(tenant, owner.getId(), null, "req", thread.getId(), null,
                java.util.Set.of("read_skill"));
        var result = (ToolCallResult.Success) registry.handler(call.name()).orElseThrow().execute(call, context).join();
        var messages = new java.util.ArrayList<>(first.messages());
        messages.add(new MessageEntry(LlmRole.ASSISTANT, null, null, mapper.writeValueAsString(List.of(Map.of(
                "id", "c", "type", "function", "function", Map.of("name", call.name(), "arguments", call.arguments()))))));
        messages.add(new MessageEntry(LlmRole.TOOL, result.content(), "c", null, null, result.serverTag()));
        var next = pipeline.validateFinalRequest(new ChatCompletionRequest(base, messages, false, null,
                first.maxOutputTokens(), first.tools(), null, null, null, first.metadata(), first.auxiliaryFields()), route);
        assertThat(next.messages().getLast().content()).isEqualTo("Loaded.");
        assertThat(pipeline.validateFinalRequest(next, route)).isEqualTo(next);
        for (var turn : List.of(first, next)) {
            var policy = turn.messages().stream().filter(m -> m.role() == LlmRole.SYSTEM || m.role() == LlmRole.DEVELOPER)
                    .map(MessageEntry::content).collect(java.util.stream.Collectors.joining("\n\n"));
            assertThat(policy).containsOnlyOnce("<antArtifact ").containsOnlyOnce("Use concise explanations.");
            assertThat(policy.contains("type=\"code\"")).isEqualTo(turn == next);
            for (var adapter : List.<LlmAdapter>of(new OpenAiAdapter(mapper), new LocalAdapter(mapper),
                    new AnthropicAdapter(mapper), new GoogleAdapter(mapper))) {
                var wire = mapper.readTree(adapter.translateRequest(turn, route));
                var schemas = wire.path("tools");
                if (adapter instanceof GoogleAdapter) {
                    assertThat(wire.at("/systemInstruction/parts/0/text").asString()).isEqualTo(policy);
                    schemas = schemas.at("/0/functionDeclarations");
                } else if (adapter instanceof AnthropicAdapter) {
                    assertThat(wire.path("system").asString()).isEqualTo(policy);
                } else {
                    assertThat(wire.at("/messages/0/role").asString())
                            .isEqualTo(reasoning && adapter instanceof OpenAiAdapter ? "developer" : "system");
                    assertThat(wire.at("/messages/0/content").asString()).isEqualTo(turn.messages().getFirst().content());
                }
                var names = new java.util.ArrayList<String>();
                for (var schema : schemas) names.add(schema.path("function").isObject()
                        ? schema.at("/function/name").asString() : schema.path("name").asString());
                assertThat(names).containsExactlyElementsOf(turn.tools().stream().map(ToolDefinition::name).toList());
                assertThat(wire.toString()).containsOnlyOnce("<antArtifact ").doesNotContain("nyravio.skill.");
            }
        }
        chat.setCapabilities(" function_calling ,TEXT_OUTPUT, text_input, FUNCTION_CALLING, FUTURE_FLAG"
                + (reasoning ? ", developer_instructions" : ""));
        models.save(chat);
        assertThat(pipeline.validateFinalRequest(next, route)).isEqualTo(next);

        chat.setCapabilities("TEXT_OUTPUT");
        models.save(chat);
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> pipeline.validateFinalRequest(next, route))
                .isInstanceOf(IllegalStateException.class).hasMessage("Model capabilities changed during execution");
        var revoked = pipeline.validateFinalRequest(first, route);
        assertThat(revoked.metadata().capabilities()).containsExactly(ai.evacortex.nyravio.model.ModelCapability.TEXT_OUTPUT);
        assertThat(revoked.tools()).isEmpty();
        assertThat(revoked.supportsTools()).isFalse();
        assertThat(new LocalAdapter(mapper).translateRequest(revoked, route)).doesNotContain("read_skill");
    }
    @Autowired ManagedConversationHistoryService history;
    @Autowired ai.evacortex.nyravio.memory.PersonalMemoryService memory;

    @Test
    void switchingModelsAfterDeletionCannotReplayLegacyMemoryOperationsOverHttp() {
        var result = memory.storeFact(new ai.evacortex.nyravio.memory.StoreFactCommand.UserDirect(
                tenant, owner.getId(), "expired-value", "general", null, null, null, false));
        var fact = ((ai.evacortex.nyravio.memory.MemoryOperationResult.Stored) result).fact();
        var batch = new ChatMessage(thread.getId(), tenant, MessageRole.ASSISTANT, null, "text/plain");
        batch.setModelId(task.getId());
        batch.setToolCalls("""
                [{"id":"legacy-save","name":"remember","args":{"content":"expired-value"}},
                 {"id":"legacy-delete","name":"forget","input":{"ref":"expired-reference"}}]
                """);
        var previous = messages.save(batch);
        assertThat(memory.forgetById(tenant, owner.getId(), fact.getId(), fact.getVersion()))
                .isInstanceOf(ai.evacortex.nyravio.memory.MemoryOperationResult.Forgotten.class);
        for (String id : List.of("legacy-save", "legacy-delete")) {
            var response = new ChatMessage(thread.getId(), tenant, MessageRole.TOOL,
                    id.equals("legacy-save") ? "stored" : "forgotten", "text/plain");
            response.setParentMessageId(previous.getId());
            response.setToolCallId(id);
            previous = messages.save(response);
        }
        thread.setActiveHeadMessageId(previous.getId());
        threads.save(thread);
        var restored = history.forNewUserMessage(thread.getId(), tenant, owner.getId(), "Next question");
        var request = new ChatCompletionRequest(chat.getId(), restored, true, null, 512, null, null, null,
                null, new RequestMetadata(owner.getId(), null, "req", Role.USER), Map.of("chat_id", thread.getId()));
        completions.complete(request).blockLast(java.time.Duration.ofSeconds(15));
        assertThat(payloads).hasSize(1);
        assertThat(payloads.getFirst().get("messages").toString()).contains("Next question")
                .doesNotContain("expired-value", "expired-reference", "legacy-save", "legacy-delete");
        assertThat(messages.findById(batch.getId()).orElseThrow().getToolCalls()).contains("expired-value");
    }
}
