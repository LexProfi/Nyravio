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
import ai.evacortex.nyravio.llm.AuthStrategy;
import ai.evacortex.nyravio.llm.CompletionService;
import ai.evacortex.nyravio.llm.ProviderCatalogueEditor;
import ai.evacortex.nyravio.llm.ProviderConnectionRequest;
import ai.evacortex.nyravio.llm.ProviderType;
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
        editor.delete(0, other.getId());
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
}
