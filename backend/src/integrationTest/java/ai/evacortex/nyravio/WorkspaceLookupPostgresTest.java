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
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ai.evacortex.nyravio.artifact.ArtifactService;
import ai.evacortex.nyravio.event.EventLogRepository;
import ai.evacortex.nyravio.identity.Role;
import ai.evacortex.nyravio.identity.User;
import ai.evacortex.nyravio.identity.UserRepository;
import ai.evacortex.nyravio.llm.*;
import ai.evacortex.nyravio.preferences.ConversationSearchConsent;
import ai.evacortex.nyravio.tenant.Tenant;
import ai.evacortex.nyravio.tenant.TenantRepository;
import ai.evacortex.nyravio.tool.BuiltInToolRegistry;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

class WorkspaceLookupPostgresTest extends PostgresIntegrationTestBase {
    @Autowired BuiltInToolRegistry registry;
    @Autowired UserRepository users;
    @Autowired JdbcTemplate jdbc;
    @Autowired ConversationSearchConsent consent;
    @Autowired ArtifactService artifacts;
    @Autowired List<PipelineStage> stages;
    @Autowired TenantRepository tenants;
    @Autowired EventLogRepository eventLog;

    // Event buffers can outlive a clean migration in another Spring test context.
    // Each fixture needs its own tenant sequence, including committed receipts.
    private final String tenant = UUID.randomUUID().toString();

    @org.junit.jupiter.api.BeforeEach
    void bindTenant() {
        ai.evacortex.nyravio.tenant.TenantContext.set(tenant);
        tenants.save(new Tenant(tenant, "Workspace"));
    }

    @org.junit.jupiter.api.AfterEach
    void clearTenant() { ai.evacortex.nyravio.tenant.TenantContext.clear(); }

    private String id() { return UUID.randomUUID().toString(); }

    private String user() {
        return users.save(new User(tenant, id() + "@example.test", "Reader", "unused", Role.USER)).getId();
    }

    private String chat(String owner, String title) {
        String id = id();
        jdbc.update("""
                insert into chat_threads(id,tenant_id,owner_id,title,created_at,updated_at)
                values (?,?,?,?,now(),now())
                """, id, tenant, owner, title);
        return id;
    }

    private String message(String chat, String text) {
        String id = id();
        jdbc.update("""
                insert into chat_messages(id,thread_id,tenant_id,role,content,created_at)
                values (?,?,?,'USER',?,clock_timestamp())
                """, id, chat, tenant, text);
        jdbc.update("update chat_threads set active_head_message_id=? where id=?", id, chat);
        return id;
    }

    private ToolDispatchContext context(String user, String thread) {
        return new ToolDispatchContext(tenant, user, null, id(), thread, null,
                Set.of("search_conversations", "read_conversation", "read_artifact"),
                new ExecutionControl(Instant.now().plusSeconds(60)));
    }

    private ToolCallResult run(ToolDispatchContext context, String name, String args) {
        return registry.handler(name).orElseThrow()
                .execute(new AccumulatedToolCall(0, id(), name, args), context).join();
    }

    @Test
    void anchorsAreScopedToOneExecutionAndRevocationStopsRedispatch() {
        String owner = user(), other = user(), current = chat(owner, "Current"), prior = chat(owner, "Earlier");
        String term = "iris" + id().replace("-", "");
        message(prior, "Nearby");
        String hit = message(prior, term);
        message(chat(other, "Foreign"), term);
        String project = id(), scoped = chat(owner, "Separate");
        jdbc.update("insert into projects(id,tenant_id,owner_id,name,created_at,updated_at) values (?,?,?,?,now(),now())",
                project, tenant, owner, "Sample");
        jdbc.update("update chat_threads set project_id=? where id=?", project, scoped);
        message(scoped, term);
        message(current, term);
        var context = context(owner, current);
        String query = "{\"query\":\"" + term + "\"}";
        String read = "{\"messageId\":\"" + hit + "\"}";
        assertThat(consent.allowed(tenant, owner)).isFalse();
        assertThat(run(context, "search_conversations", query)).isInstanceOf(ToolCallResult.Failure.class);
        assertThat(consent.update(tenant, owner, true)).isTrue();
        assertThat(consent.allowed("another-tenant", owner)).isFalse();
        assertThat(consent.allowed(tenant, other)).isFalse();
        assertThat(run(context, "read_conversation", read)).isInstanceOf(ToolCallResult.Failure.class);
        var found = (ToolCallResult.Success) run(context, "search_conversations", query);
        assertThat(found.content()).contains(hit, "Earlier").doesNotContain("Foreign", "Current", "Separate");
        var result = (ToolCallResult.Success) run(context, "read_conversation", read);
        assertThat(result.content()).contains("Nearby");
        assertThat(run(context(owner, current), "read_conversation", read)).isInstanceOf(ToolCallResult.Failure.class);
        var stage = stages.stream().filter(s -> s.getClass().getSimpleName().equals("WorkspaceTools"))
                .findFirst().orElseThrow();
        var request = new ChatCompletionRequest("model", List.of(new MessageEntry(LlmRole.TOOL,
                result.content(), result.toolCallId(), null, null, result.serverTag())), true, null, null,
                List.of(registry.handler("read_conversation").orElseThrow().toolDefinition()),
                null, null, null, new RequestMetadata(owner, null, id()),
                Map.of("chat_id", current, PipelineRequestKeys.MODEL_SUPPORTS_TOOLS, "true"));
        var route = new ProviderRoute(null, tenant, id());
        var searchOnly = new ChatCompletionRequest("model", List.of(new MessageEntry(LlmRole.TOOL,
                found.content(), found.toolCallId(), null, null, found.serverTag())), true, null, null,
                request.tools(), null, null, null, request.metadata(), request.auxiliaryFields());
        var validated = stage.beforeModelDispatch(searchOnly, route);
        assertThat(validated.auxiliaryFields()).containsEntry(PipelineRequestKeys.CONVERSATION_HIT, "true");
        stage.beforeModelDispatch(request, route);
        consent.update(tenant, owner, false);
        assertThatThrownBy(() -> stage.beforeModelDispatch(request, route)).isInstanceOf(IllegalStateException.class);
        assertThat(run(context, "read_conversation", read)).isInstanceOf(ToolCallResult.Failure.class);
    }

    @Autowired ai.evacortex.nyravio.llm.ManagedConversationHistoryService history;

    @Test
    void reopenedCanvasUsesEditedBodyAndModelIdentifierInsteadOfNewerChart() {
        String owner = user(), thread = chat(owner, "Workspace");
        message(thread, "Create page");
        String page = message(thread, "Page ready");
        message(thread, "Plot sales");
        String chart = message(thread, "Chart ready");
        jdbc.update("update chat_messages set role='ASSISTANT', content='' where id in (?,?)", page, chart);
        String handle = id();
        var base = artifacts.saveGenerated(thread, tenant, owner, page, handle, "page", "document",
                "Page", "html", "<main>before</main>");
        artifacts.saveEdit(base, owner, "<main>edited</main>");
        artifacts.saveArtifact(thread, tenant, owner, chart, id(), "chart", "Sales", "json", "chart-body");
        assertThat(artifacts.selectedContext(thread, tenant, handle, "1"))
                .contains("historical", "read only", "<main>before</main>").doesNotContain("edited");
        assertThatThrownBy(() -> artifacts.selectedContext(thread, id(), handle, null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> artifacts.selectedContext(chat(owner, "Other"), tenant, handle, null))
                .isInstanceOf(IllegalArgumentException.class);
        var prepared = history.prepareTurn(thread, tenant, owner, "Change the open page", id(),
                null, null, chart, List.of(), handle, "2");
        var selected = prepared.messages().get(prepared.messages().size() - 2);
        assertThat(prepared.messages()).noneMatch(m -> m.role() == LlmRole.ASSISTANT);
        assertThat(selected.role()).isEqualTo(LlmRole.USER);
        assertThat(selected.name()).isEqualTo("nyravio.canvas");
        assertThat(selected.content()).contains("version 2", "identifier=\"page\"", "<main>edited</main>")
                .doesNotContain(handle, "before", "chart-body");
        jdbc.update("update chat_messages set truncated=true where id=?", page);
        assertThatThrownBy(() -> artifacts.selectedContext(thread, tenant, handle, null))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void artifactOffsetsCountUnicodeAndEndWithoutAnotherPage() {
        String owner = user(), thread = chat(owner, "Pages"), key = id();
        artifacts.saveArtifact(thread, tenant, owner, message(thread, "Create"), key,
                "code", "Example", "js", "a".repeat(4095) + "🌱tail");
        var scope = context(owner, thread);
        String args = "{\"identifier\":\"" + key + "\"";
        assertThat(((ToolCallResult.Success) run(scope, "read_artifact", args + "}")).content())
                .contains("\"nextOffset\":4096", "🌱").doesNotContain("tail");
        assertThat(((ToolCallResult.Success) run(scope, "read_artifact",
                args + ",\"offset\":4096,\"version\":1}")).content())
                .contains("\"text\":\"tail\"").doesNotContain("\"nextOffset\":4100");
    }

    @Test void revalidatedPagesCertifyOnlyTheirOwnUnicodeRangesUntilEdited() {
        String owner = user(), thread = chat(owner, "Source"), key = id();
        var base = artifacts.saveArtifact(thread, tenant, owner, message(thread, "Create"), key,
                "code", "Example", "js", "🌱".repeat(4096) + "tail");
        var scope = context(owner, thread);
        var stage = stages.stream().filter(s -> s.getClass().getSimpleName().equals("WorkspaceTools"))
                .findFirst().orElseThrow();
        var route = new ProviderRoute(null, tenant, id());
        int offset = 0;
        while (offset < 4100) {
            var result = (ToolCallResult.Success) run(scope, "read_artifact",
                    "{\"identifier\":\"" + key + "\",\"offset\":" + offset + ",\"version\":1}");
            var request = new ChatCompletionRequest("model", List.of(new MessageEntry(LlmRole.TOOL,
                    result.content(), result.toolCallId(), null, null, result.serverTag())), true, null, null,
                    List.of(registry.handler("read_artifact").orElseThrow().toolDefinition()),
                    null, null, null, new RequestMetadata(owner, null, id()),
                    Map.of("chat_id", thread, PipelineRequestKeys.MODEL_SUPPORTS_TOOLS, "true"));
            var page = stage.beforeModelDispatch(request, route).messages().getFirst().canvas().getFirst();
            assertThat(page.start()).isEqualTo(offset);
            assertThat(page.end()).isBetween(offset + 1, 4100);
            assertThat(page.length()).isEqualTo(4100);
            offset = page.end();
            if (offset == 4100) {
                artifacts.saveEdit(base, owner, "v2");
                assertThatThrownBy(() -> stage.beforeModelDispatch(request, route)).isInstanceOf(IllegalStateException.class);
            }
        }
    }

    @Test
    void artifactReadsFollowTheActiveBranchAndRejectStalePageVersions() {
        String owner = user(), current = chat(owner, "Current"), anchor = message(current, "Create");
        var context = context(owner, current);
        String key = id();
        var base = artifacts.saveArtifact(current, tenant, owner, anchor, key, "code", "Example", "js", "initial");
        artifacts.saveEdit(base, owner, "edited");
        String args = "{\"identifier\":\"" + key + "\"}";
        assertThat(((ToolCallResult.Success) run(context, "read_artifact", args)).content())
                .contains("edited").doesNotContain("initial");
        assertThat(run(context, "read_artifact", "{\"identifier\":\"" + key + "\",\"offset\":1,\"version\":1}"))
                .isInstanceOf(ToolCallResult.Failure.class);
        for (String invalid : List.of(",\"unknown\":1", ",\"offset\":0.5", ",\"offset\":\"0\"")) {
            assertThat(run(context, "read_artifact", args.substring(0, args.length() - 1) + invalid + "}"))
                    .isInstanceOf(ToolCallResult.Failure.class);
        }
        assertThat(run(context(owner, chat(owner, "Another")), "read_artifact", args))
                .isInstanceOf(ToolCallResult.Failure.class);
        jdbc.update("update chat_messages set truncated=true where id=?", anchor);
        assertThat(run(context, "read_artifact", args)).isInstanceOf(ToolCallResult.Failure.class);
    }

    @Autowired ai.evacortex.nyravio.memory.UserFactRepository facts;

    @Autowired ai.evacortex.nyravio.admin.AdminConfigRepository settings;

    @Test
    void injectionOptOutAllowsSearchButInvalidConfigurationRevokesEvenPriorResults() {
        var owner = user();
        var current = chat(owner, "Memory");
        var context = context(owner, current).withAllowedToolNames(Set.of("search_memory"));
        var entry = new ai.evacortex.nyravio.admin.AdminConfigEntry(tenant, "personal-memory");
        entry.setConfigValue("{\"autoInjectionEnabled\":false}");
        entry.setUpdatedAt(Instant.now());
        settings.save(entry);
        facts.save(new ai.evacortex.nyravio.memory.UserFact(
                tenant, owner, "alpine QuartzBridge77", "preference", current, null, 1.0));
        String query = "{\"query\":\"alpine\"}";
        var result = (ToolCallResult.Success) run(context, "search_memory", query);
        assertThat(result.content()).contains("QuartzBridge77");
        var stage = stages.stream().filter(s -> s.getClass().getSimpleName().equals("WorkspaceTools"))
                .findFirst().orElseThrow();
        var request = new ChatCompletionRequest("model", List.of(new MessageEntry(LlmRole.TOOL,
                result.content(), result.toolCallId(), null, null, result.serverTag())), true, null, null,
                List.of(registry.handler("search_memory").orElseThrow().toolDefinition()),
                null, null, null, new RequestMetadata(owner, null, id()),
                Map.of("chat_id", current, PipelineRequestKeys.MODEL_SUPPORTS_TOOLS, "true"));
        var route = new ProviderRoute(null, tenant, id());
        assertThat(stage.beforeModelDispatch(request, route).messages().getFirst().content())
                .contains("QuartzBridge77");

        entry.setConfigValue("{\"autoInjectionEnabled\":\"false\"}");
        settings.save(entry);
        assertThat(run(context, "search_memory", query)).isInstanceOf(ToolCallResult.Failure.class);
        assertThatThrownBy(() -> stage.beforeModelDispatch(request, route))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("Workspace context changed");
    }

    @Test
    void manualRecallUsesTheCallersVisibleActiveFacts() {
        var owner = user();
        var current = chat(owner, "Memory");
        var context = context(owner, current).withAllowedToolNames(Set.of("search_memory"));
        String question = "{\"query\":\"coastal\"}";
        var active = facts.save(new ai.evacortex.nyravio.memory.UserFact(
                tenant, owner, "coastal landscape", "preference", current, null, 1.0));
        facts.save(new ai.evacortex.nyravio.memory.UserFact(
                tenant, user(), "coastal foreign", "preference", null, null, 1.0));
        facts.save(new ai.evacortex.nyravio.memory.UserFact(
                tenant, owner, "coastal park", "preference", current, null, 1.0));
        var result = (ToolCallResult.Success) run(context, "search_memory", question);
        assertThat(result.content()).contains("coastal landscape").doesNotContain("foreign");
        active.setForgotten(true);
        facts.save(active);
        var stage = stages.stream().filter(s -> s.getClass().getSimpleName().equals("WorkspaceTools"))
                .findFirst().orElseThrow();
        var request = new ChatCompletionRequest("model", List.of(new MessageEntry(LlmRole.TOOL,
                result.content(), result.toolCallId(), null, null, result.serverTag())), true, null, null,
                List.of(registry.handler("search_memory").orElseThrow().toolDefinition()),
                null, null, null, new RequestMetadata(owner, null, id()),
                Map.of("chat_id", current, PipelineRequestKeys.MODEL_SUPPORTS_TOOLS, "true"));
        var route = new ProviderRoute(null, tenant, id());
        var next = stage.beforeModelDispatch(request, route);
        assertThat(next.messages().getFirst().content()).contains("coastal park", "origin")
                .doesNotContain("landscape", "foreign");
        assertThat(next.messages().getFirst().toolCallId()).isEqualTo(result.toolCallId());
        assertThat(stage.beforeModelDispatch(next, route)).isEqualTo(next);
        var updated = (ToolCallResult.Success) run(context, "search_memory", question);
        assertThat(updated.content()).doesNotContain("coastal landscape", "foreign");
    }

    @Autowired ai.evacortex.nyravio.chat.ThreadService threads;
    @Autowired ai.evacortex.nyravio.chat.MessageService messages;

    @Test
    void onlyTheOwnerCanClearTheCurrentAnswerAndReadingDoesNotReorderThreads() {
        String owner = user(), thread = chat(owner, "Read");
        assertThat(threads.getThread(thread, tenant, owner).getUnreadAnswerId()).isNull();
        String first = message(thread, "Ask");
        var role = ai.evacortex.nyravio.chat.MessageRole.ASSISTANT;
        var one = messages.createMessage(thread, tenant, owner, role, "Answer", null,
                null, null, first, null, null, "stop", null);
        assertThat(threads.getThread(thread, tenant, owner).getUnreadAnswerId()).isEqualTo(one.getId());
        var two = messages.createMessage(thread, tenant, owner, role, "", null,
                null, null, one.getId(), null, null, "stop", null);
        var before = threads.getThread(thread, tenant, owner);
        assertThat(threads.acknowledge(thread, tenant, owner, one.getId()).unreadAnswerId()).isEqualTo(two.getId());
        assertThatThrownBy(() -> threads.acknowledge(thread, tenant, user(), two.getId()))
                .isInstanceOf(ai.evacortex.nyravio.chat.ThreadNotFoundException.class);
        assertThatThrownBy(() -> threads.acknowledge(thread, id(), owner, two.getId()))
                .isInstanceOf(ai.evacortex.nyravio.chat.ThreadNotFoundException.class);
        var read = threads.acknowledge(thread, tenant, owner, two.getId());
        assertThat(read.unreadAnswerId()).isNull();
        assertThat(read.readRevision()).isEqualTo(before.getReadRevision() + 1);
        assertThat(threads.acknowledge(thread, tenant, owner, two.getId())).isEqualTo(read);
        assertThat(threads.getThread(thread, tenant, owner).getUpdatedAt()).isEqualTo(before.getUpdatedAt());
        assertThat(eventLog.findAfterSequence(tenant, 0))
                .filteredOn(event -> "thread.read_state".equals(event.getEventType()))
                .hasSize(3)
                .allSatisfy(event -> {
                    assertThat(event.getTargetId()).isEqualTo(owner);
                    assertThat(event.getPayload()).contains(thread, "readRevision");
                });
    }

    @Test
    void hiddenSiblingCannotSupplyCanvasContentsOrConsumeTheNextEditVersion() {
        String owner = user(), thread = chat(owner, "Canvas"), key = id();
        String left = message(thread, "Left"), right = message(thread, "Right");
        jdbc.update("update chat_messages set role='ASSISTANT' where id in (?,?)", left, right);
        var base = artifacts.saveArtifact(thread, tenant, owner, left, key, "code", "A", "js", "left");
        artifacts.saveArtifact(thread, tenant, owner, right, key, "code", "B", "js", "right");
        jdbc.update("update chat_messages set truncated=true where id=?", right);
        assertThat(artifacts.getLatestArtifact(key, tenant).getContent()).isEqualTo("left");
        assertThat(artifacts.listVersions(key, tenant)).hasSize(1);
        assertThat(artifacts.listByThread(thread, tenant)).extracting(a -> a.getContent()).containsExactly("left");
        assertThat(artifacts.getArtifactVersion(key, tenant, 2)).isNull();
        assertThat(artifacts.saveEdit(base, owner, "edited").getVersion()).isEqualTo(3);
        assertThat(artifacts.selectedContext(thread, tenant, key, "3")).contains("edited");
    }

    @Test
    void memorySearchMarksPartialFactsWithoutSplittingUnicode() {
        var owner = user();
        var current = chat(owner, "Memory");
        var context = context(owner, current).withAllowedToolNames(Set.of("search_memory"));
        String prefix = "coastal " + "x".repeat(591);
        var original = facts.save(new ai.evacortex.nyravio.memory.UserFact(
                tenant, owner, prefix + "🌊 harbour", "preference", current, null, 1.0));
        var result = (ToolCallResult.Success) run(context, "search_memory", "{\"query\":\"coastal\"}");
        assertThat(result.content()).contains(prefix + "🌊…").doesNotContain("harbour");
        var matcher = java.util.regex.Pattern.compile("mem:[a-f0-9-]{36}").matcher(result.content());
        assertThat(matcher.find()).isTrue();
        String args = "{\"query\":\"" + matcher.group() + "\"}";
        assertThat(((ToolCallResult.Success) run(context, "search_memory", args)).content())
                .contains("harbour", "global");
        var another = context(owner, current).withAllowedToolNames(Set.of("search_memory"));
        assertThat(run(another, "search_memory", args)).isInstanceOf(ToolCallResult.Failure.class);
        original.setForgotten(true);
        facts.save(original);
        assertThat(run(context, "search_memory", args)).isInstanceOf(ToolCallResult.Failure.class);
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings = {"forget", "remember"})
    void confirmedMutationRetiresBothSearchAndFullReadBeforeNextWireRequest(String mutation) {
        var owner = user();
        var current = chat(owner, "Review");
        var source = message(current, "I prefer mountain trails.");
        var context = new ToolDispatchContext(tenant, owner, null, id(), current, null,
                Set.of("search_memory", mutation), new ExecutionControl(Instant.now().plusSeconds(60)),
                id(), source, 0);
        var original = facts.save(ai.evacortex.nyravio.memory.UserFact.withProvenance(
                tenant, owner, "I prefer coastal walks", "preference", current, null, null,
                ai.evacortex.nyravio.memory.OriginAuthor.ASSISTANT,
                ai.evacortex.nyravio.memory.ExtractionMethod.TOOL_EXTRACTION,
                ai.evacortex.nyravio.memory.ActorType.ASSISTANT, null, null, null));
        var mapper = new tools.jackson.databind.ObjectMapper();
        var stage = stages.stream().filter(s -> s.getClass().getSimpleName().equals("WorkspaceTools"))
                .findFirst().orElseThrow();
        var route = new ProviderRoute(null, tenant, id());
        List<MessageEntry> entries = new java.util.ArrayList<>();
        entries.add(new MessageEntry(LlmRole.USER, "Review preferences", null, null));
        var tools = List.of(registry.handler("search_memory").orElseThrow().toolDefinition(),
                registry.handler(mutation).orElseThrow().toolDefinition());
        String ref = null;
        for (int round = 0; round < 3; round++) {
            var name = round == 2 ? mutation : "search_memory";
            String args = switch (round) {
                case 0 -> "{\"query\":\"coastal\"}";
                case 1 -> mapper.writeValueAsString(Map.of("query", ref));
                default -> mapper.writeValueAsString(mutation.equals("forget") ? Map.of("description", ref)
                        : Map.of("fact", "I prefer mountain trails", "origin_hint", "direct",
                                "category", "preference", "relation", Map.of("type", "supersedes", "target", ref)));
            };
            var call = new AccumulatedToolCall(0, id(), name, args);
            var handler = registry.handler(name).orElseThrow();
            var result = (ToolCallResult.Success) handler.execute(call, context).join();
            if (round == 0) {
                var match = java.util.regex.Pattern.compile("mem:[a-f0-9-]{36}").matcher(result.content());
                assertThat(match.find()).isTrue();
                ref = match.group();
            }
            if (round == 2) {
                assertThat(result.content()).isEqualTo(mutation.equals("forget") ? "forgotten" : "superseded");
                assertThat(facts.findById(original.getId()).orElseThrow().isForgotten()).isTrue();
            }
            entries.add(new MessageEntry(LlmRole.ASSISTANT, null, null,
                    ToolLoopOrchestrator.serializeToolCallsForHistory(List.of(call))));
            entries.add(new MessageEntry(LlmRole.TOOL, result.content(), call.toolCallId(), null,
                    null, result.serverTag()));
            var request = new ChatCompletionRequest("model", List.copyOf(entries), true, null, 512,
                    tools, null, null, null, new RequestMetadata(owner, null, id()),
                    Map.of("chat_id", current, PipelineRequestKeys.MODEL_SUPPORTS_TOOLS, "true"));
            var next = stage.beforeModelDispatch(request, route);
            assertThat(next.messages()).hasSize(entries.size());
            for (LlmAdapter adapter : List.of(new GoogleAdapter(mapper), new AnthropicAdapter(mapper),
                    new LocalAdapter(mapper), new OpenAiAdapter(mapper))) {
                var wire = adapter.translateRequest(next, null).toString();
                assertThat(wire).doesNotContain(original.getId(), PipelineRequestKeys.WORKSPACE_RESULT_PREFIX);
                if (round < 2) assertThat(wire).contains("coastal walks", "inferred, unconfirmed");
                else assertThat(wire).contains(result.content()).doesNotContain("coastal walks");
            }
        }
    }

    @Test void promotionRequiresTheExactVisibleAssistantSourceAndReusesEditedVersions() {
        String owner = user(), thread = chat(owner, "Inline");
        String body = "flowchart LR\n A-->B";
        String answer = message(thread, "Text\r\n~~~mermaid\r\n" + body + "\r\n~~~\nMore");
        assertThatThrownBy(() -> artifacts.promote(thread, tenant, owner, answer, 1, body))
                .isInstanceOf(ArtifactService.RevisionConflict.class);
        jdbc.update("update chat_messages set role='ASSISTANT' where id=?", answer);
        String foreign = user();
        assertThatThrownBy(() -> artifacts.promote(thread, tenant, foreign, answer, 1, body))
                .isInstanceOf(ArtifactService.RevisionConflict.class);
        assertThatThrownBy(() -> artifacts.promote(thread, id(), owner, answer, 1, body))
                .isInstanceOf(ArtifactService.RevisionConflict.class);
        assertThatThrownBy(() -> artifacts.promote(thread, tenant, owner, answer, 1, "changed"))
                .isInstanceOf(ArtifactService.RevisionConflict.class);
        var original = artifacts.promote(thread, tenant, owner, answer, 1, body);
        assertThat(original.getType()).isEqualTo("diagram");
        assertThat(artifacts.recentSources(thread, tenant, List.of(answer))).isEmpty();
        artifacts.saveEdit(original, owner, "graph TD; X-->Y");
        var again = artifacts.promote(thread, tenant, owner, answer, 1, body);
        assertThat(again.getArtifactId()).isEqualTo(original.getArtifactId());
        assertThat(again.getVersion()).isEqualTo(2);
        assertThat(again.getContent()).contains("X-->Y");
        String next = message(thread, "Edit");
        jdbc.update("update chat_messages set role='ASSISTANT' where id=?", next);
        var revision = artifacts.saveGenerated(thread, tenant, owner, next, original.getArtifactId(),
                original.getModelIdentifier(), "diagram", "Updated", "mermaid", "graph TD; Y-->Z", 2);
        assertThat(artifacts.promote(thread, tenant, owner, answer, 1, body).getId()).isEqualTo(revision.getId());
        assertThat(jdbc.queryForObject("select content from chat_messages where id=?", String.class, answer))
                .contains(body).doesNotContain("X-->Y");
        jdbc.update("update chat_messages set truncated=true where id=?", answer);
        assertThatThrownBy(() -> artifacts.promote(thread, tenant, owner, answer, 1, body))
                .isInstanceOf(ArtifactService.RevisionConflict.class);
    }
}
