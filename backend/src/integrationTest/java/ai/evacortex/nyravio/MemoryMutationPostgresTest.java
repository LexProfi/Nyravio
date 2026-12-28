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

import ai.evacortex.nyravio.admin.AdminConfigEntry;
import ai.evacortex.nyravio.admin.AdminConfigRepository;
import ai.evacortex.nyravio.audit.AuditService;
import ai.evacortex.nyravio.chat.ChatMessage;
import ai.evacortex.nyravio.chat.ChatThread;
import ai.evacortex.nyravio.chat.MessageRepository;
import ai.evacortex.nyravio.chat.MessageRole;
import ai.evacortex.nyravio.chat.ThreadRepository;
import ai.evacortex.nyravio.common.AdvisoryLockService;
import ai.evacortex.nyravio.embedding.EmbeddingAdapter;
import ai.evacortex.nyravio.embedding.EmbeddingAdapterResolver;
import ai.evacortex.nyravio.identity.Role;
import ai.evacortex.nyravio.identity.User;
import ai.evacortex.nyravio.identity.UserRepository;
import ai.evacortex.nyravio.memory.*;
import ai.evacortex.nyravio.memory.MemoryOperationResult.*;
import ai.evacortex.nyravio.project.Project;
import ai.evacortex.nyravio.project.ProjectAccessPolicy;
import ai.evacortex.nyravio.project.ProjectRepository;
import ai.evacortex.nyravio.tenant.*;
import java.time.Instant;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.config.AutowireCapableBeanFactory;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.domain.PageRequest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

import static ai.evacortex.nyravio.memory.FactRelation.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

class MemoryMutationPostgresTest extends PostgresIntegrationTestBase {
    private PersonalMemoryService memory;
    private PersonalMemoryService fallback;
    @Autowired UserFactRepository facts;
    @Autowired FactCorrectionRepository corrections;
    @Autowired MemoryFactVectorRepository vectors;
    @Autowired MemoryOperationLedger ledger;
    @Autowired TenantRepository tenants;
    @Autowired UserRepository users;
    @Autowired ProjectRepository projects;
    @Autowired ThreadRepository threads;
    @Autowired ai.evacortex.nyravio.chat.ThreadService threadService;
    @Autowired MessageRepository messages;
    @Autowired AdminConfigRepository settings;
    @Autowired TransactionTemplate transaction;
    @Autowired ObjectMapper mapper;
    @Autowired JdbcTemplate jdbc;
    @Autowired AutowireCapableBeanFactory beans;
    @Autowired AuditService audit;
    @Autowired AdvisoryLockService locks;
    @Autowired MemoryModuleConfigResolver config;
    @Autowired ProjectAccessPolicy access;
    @Autowired MemoryOperationPolicy policy;
    @Autowired MemoryGroundingService grounding;
    @Autowired MemoryCandidates candidates;

    private final String tenant = "memory-" + UUID.randomUUID();
    private final EmbeddingAdapter encoder = mock(EmbeddingAdapter.class);
    private String user;
    private ChatMessage source;

    @BeforeEach
    void setUp() {
        TenantContext.set(tenant);
        tenants.save(new Tenant(tenant, "Memory"));
        user = addUser("owner");
        var thread = threads.save(new ChatThread(tenant, user, "Preferences", null, null, null));
        source = messages.save(new ChatMessage(thread.getId(), tenant, MessageRole.USER, "I like tea", "text"));
        // A separate Spring test context would clean the shared PostgreSQL schema.
        // Apply the normal transaction advice to a local instance with a deterministic encoder.
        var adapters = mock(EmbeddingAdapterResolver.class);
        var index = new MemoryVectorService(vectors, adapters, facts, locks, transaction.getTransactionManager(), Runnable::run, java.time.Duration.ofSeconds(5));
        fallback = new PersonalMemoryService(facts, corrections, audit, locks, config, access,
                policy, grounding, ledger, index);
        var service = new PersonalMemoryService(facts, corrections, audit, locks, config, access,
                policy, grounding, ledger, index, candidates);
        memory = (PersonalMemoryService) beans.initializeBean(service, "memoryWithLocalEncoder");
        when(adapters.resolve(tenant)).thenReturn(Optional.of(encoder));
        when(encoder.modelId()).thenReturn("local");
        when(encoder.dimensions()).thenReturn(2);
        when(encoder.encode(anyString(), org.mockito.ArgumentMatchers.anyLong(), any())).thenCallRealMethod();
        when(encoder.encode(anyString())).thenReturn(new float[]{1, 0});
        when(encoder.encodeBatch(anyList())).thenAnswer(call ->
                Collections.nCopies(call.<List<String>>getArgument(0).size(), new float[]{1, 0}));
    }

    @AfterEach
    void clearTenant() {
        TenantContext.clear();
    }

    private String addUser(String name) {
        return users.save(new User(tenant, name + "@example.test", name, "unused", Role.USER)).getId();
    }

    private void configure(String json) {
        var entry = new AdminConfigEntry(tenant, "personal-memory");
        entry.setConfigValue(json);
        entry.setUpdatedAt(Instant.now());
        settings.save(entry);
    }

    @Test
    void malformedInjectionFlagRevokesWritesAndSearchButPreservesOwnerManagement() {
        var fact = store("AsterQuartz72");
        var chat = source.getThreadId();
        configure("""
                {"memoryModuleEnabled":true,"toolExposureEnabled":true,"autoInjectionEnabled":"false"}
                """);

        assertThat(memory.search(tenant, user, null, fact.getContent(), chat).facts()).isEmpty();
        assertThat(memory.storeFact(tool("NoWrite73", INDEPENDENT, null, null))).isInstanceOf(PolicyDenied.class);
        assertThat(memory.storeFact(new StoreFactCommand.UserDirect(
                tenant, user, "NoCreate74", "preference", null, null))).isInstanceOf(PolicyDenied.class);
        assertThat(load(entry("NoImport75", null)).message()).startsWith("Import denied");
        assertThat(memory.forgetByDescription(tenant, user, null, fact.getContent(), UUID.randomUUID().toString(),
                chat, null, java.util.Map.of(fact.getId(), fact.getVersion()))).isInstanceOf(PolicyDenied.class);

        assertThat(memory.listFacts(tenant, user, null, null, PageRequest.of(0, 10)).getContent())
                .extracting(UserFact::getContent).containsExactly(fact.getContent());
        assertThat(mapper.writeValueAsString(memory.exportFacts(tenant, user))).contains(fact.getContent());
        assertThat(memory.updateFact(tenant, user, fact.getId(), "OwnerEdit76", fact.getCategory(),
                fact.getVersion(), false, null)).isInstanceOf(Edited.class);
        var edited = facts.findById(fact.getId()).orElseThrow();
        assertThat(edited.getContent()).isEqualTo("OwnerEdit76");
        assertThat(memory.forgetById(tenant, user, fact.getId(), edited.getVersion())).isInstanceOf(Forgotten.class);
        assertThat(active()).isEmpty();
    }

    @Test
    void extractionDefaultAppliesAtCreationAndNeverOverridesExistingChoices() {
        var original = threadService.createThread(tenant, user, null, null, null, null);
        assertThat(original.isMemoryExtractionEnabled()).isTrue();
        var draft = threadService.draftThread(tenant, user, null);
        configure("{\"perConversationMemoryExtractionDefault\":false}");
        assertThat(threadService.draftThread(tenant, user, null).isMemoryExtractionEnabled()).isFalse();
        assertThat(threadService.createThread(tenant, user, null, null, null, null)
                .isMemoryExtractionEnabled()).isFalse();
        transaction.executeWithoutResult(status ->
                threadService.insertFirstTurnThread(draft.getId(), tenant, user, null));
        assertThat(threadService.getThread(draft.getId(), tenant, user).isMemoryExtractionEnabled()).isFalse();
        assertThat(threadService.getThread(original.getId(), tenant, user).isMemoryExtractionEnabled()).isTrue();
        threadService.updateThread(draft.getId(), tenant, user, null, null, null, null, true);
        assertThat(threadService.getThread(draft.getId(), tenant, user).isMemoryExtractionEnabled()).isTrue();
    }

    private MemoryExportEntry entry(String content, String project) {
        return new MemoryExportEntry(content, "general", "user", project, null, Instant.now(), null);
    }

    private MemoryImportResponse load(MemoryExportEntry... entries) {
        return memory.importFacts(tenant, user, new MemoryImportRequest(1, tenant, List.of(entries)));
    }

    private List<UserFact> active() {
        return facts.findAllByTenantIdAndUserIdAndForgottenFalse(tenant, user, PageRequest.of(0, 20)).getContent();
    }

    private StoreFactCommand.ToolRemember tool(String content, FactRelation relation, String target, String project) {
        return new StoreFactCommand.ToolRemember(tenant, user, content, "general", source.getThreadId(),
                project, 0.9, OriginAuthor.USER, source.getId(), 0, relation, target, UUID.randomUUID().toString());
    }

    private UserFact store(String content) {
        var result = memory.storeFact(tool(content, INDEPENDENT, null, null));
        assertThat(result).isInstanceOf(Stored.class);
        return facts.findById(((Stored) result).fact().getId()).orElseThrow();
    }

    @Test
    void mixedImportPersistsOnlyAccessibleValidEntriesAndIndexesAfterCommit() {
        String other = addUser("other");
        var mine = projects.save(new Project(tenant, user, "Mine", null));
        var theirs = projects.save(new Project(tenant, other, "Private", null));
        String limit = "x".repeat(2000);
        transaction.executeWithoutResult(status -> {
            var result = load(entry("  Tea ", null), entry("TEA", null), entry("", null),
                    entry(null, null), entry(limit + "x", null), entry(limit, mine.getId()),
                    entry("private", theirs.getId()), entry("gone", "missing"));
            assertThat(result.imported()).isEqualTo(2);
            assertThat(result.skipped()).isEqualTo(3);
            assertThat(result.failed()).isEqualTo(3);
            assertThat(active()).hasSize(2);
            verify(encoder, never()).encodeBatch(anyList());
        });
        verify(encoder).encodeBatch(List.of("Tea", limit));
        assertThat(active()).extracting(UserFact::getContent).containsExactlyInAnyOrder("Tea", limit);
        for (var fact : active()) {
            assertThat(fact.getProjectId()).isEqualTo(fact.getContent().equals(limit) ? mine.getId() : null);
            assertThat(fact.getOriginAuthor()).isEqualTo(OriginAuthor.UNKNOWN);
            assertThat(fact.getLastModifiedBy()).isEqualTo(ActorType.IMPORT);
            assertThat(fact.getExtractionMethod()).isEqualTo(ExtractionMethod.IMPORT);
            assertThat(vectors.findById(fact.getId()).orElseThrow().getFactVersion()).isEqualTo(fact.getVersion());
        }
        assertThat(load(entry("tea", null)).skipped()).isOne();
        assertThat(memory.exportFacts(tenant, other).facts()).isEmpty();
        assertThat(memory.importFacts(tenant, other,
                new MemoryImportRequest(1, tenant, List.of(entry("Tea", null)))).imported()).isOne();
        assertThat(active()).hasSize(2);
    }

    @Test
    void emptyOversizedForeignAndDisabledImportsDoNotWriteOrIndex() {
        var item = entry("Tea", null);
        assertThat(load().imported()).isZero();
        assertThat(memory.importFacts(tenant, user, new MemoryImportRequest(1, tenant, null)).imported()).isZero();
        assertThat(memory.importFacts(tenant, user,
                new MemoryImportRequest(1, tenant, Collections.nCopies(1001, item))).failed()).isEqualTo(1001);
        assertThat(memory.importFacts(tenant, user, new MemoryImportRequest(1, "other", List.of(item))).failed()).isOne();
        configure("{\"memoryModuleEnabled\":false}");
        assertThat(load(item).message()).startsWith("Import denied");
        assertThat(memory.storeFact(tool("Tea", INDEPENDENT, null, null))).isInstanceOf(PolicyDenied.class);
        assertThat(active()).isEmpty();
        verifyNoInteractions(encoder);
    }

    @Test
    void quotaAllowsOnlyRemainingCapacityButExistingMatchesRemainIdempotent() {
        configure("{\"maxFactsPerUser\":2}");
        var first = store("Tea");
        var result = load(entry("tea", null), entry("Coffee", null), entry("Water", null));
        assertThat(result.imported()).isOne();
        assertThat(result.imported() + result.skipped() + result.failed()).isEqualTo(3);
        assertThat(active()).extracting(UserFact::getContent).containsExactlyInAnyOrder("Tea", "Coffee");
        assertThat(memory.storeFact(tool("Water", INDEPENDENT, null, null))).isEqualTo(new QuotaExceeded(2, 2));
        for (var relation : List.of(INDEPENDENT, EQUIVALENT)) {
            var match = (NoChange) memory.storeFact(tool("Tea", relation, "Tea", null), null, java.util.Map.of(first.getId(), first.getVersion()));
            assertThat(match.existingFact().getId()).isEqualTo(first.getId());
        }
        assertThat(memory.storeFact(tool("Different", EQUIVALENT, null, null))).isInstanceOf(ConservativeSkip.class);
        verify(encoder).encode("Tea");
    }

    @Test
    void supersessionCommitsOneCorrectionAndReplaysWithoutReindexing() {
        var old = store("Tea");
        assertThat(old.getExtractionMethod()).isEqualTo(ExtractionMethod.TOOL_EXTRACTION);
        assertThat(old.getLastModifiedBy()).isEqualTo(ActorType.ASSISTANT);
        assertThat(old.getOperationId()).isNotBlank();
        assertThat(vectors.existsById(old.getId())).isTrue();
        var change = tool("Coffee", SUPERSEDES, "Tea", null);
        assertThat(memory.storeFact(change)).isInstanceOf(NotFound.class);
        assertThat(memory.storeFact(change, null, java.util.Map.of(old.getId(), old.getVersion() + 1)))
                .isInstanceOf(NotFound.class);
        var result = (Superseded) memory.storeFact(change, null, java.util.Map.of(old.getId(), old.getVersion()));
        var next = facts.findById(result.successor().getId()).orElseThrow();
        assertThat(result.predecessorId()).isEqualTo(old.getId());
        assertThat(next.getContent()).isEqualTo("Coffee");
        assertThat(next.getOperationId()).isEqualTo(change.operationId());
        assertThat(next.getExtractionMethod()).isEqualTo(ExtractionMethod.CORRECTION);
        assertThat(next.getOriginAuthor()).isEqualTo(old.getOriginAuthor());
        assertThat(next.getSourceMessageId()).isEqualTo(source.getId());
        assertThat(next.getSourceConversationId()).isEqualTo(source.getThreadId());
        assertThat(next.getSourceMessageRevision()).isZero();
        var retired = facts.findById(old.getId()).orElseThrow();
        assertThat(retired.isForgotten()).isTrue();
        assertThat(retired.getForgottenBy()).isEqualTo(ActorType.ASSISTANT);
        assertThat(retired.getVersion()).isEqualTo(old.getVersion() + 1);
        assertThat(vectors.existsById(old.getId())).isFalse();
        assertThat(vectors.existsById(next.getId())).isTrue();
        assertThat(memory.storeFact(change)).isEqualTo(result);
        var collision = new StoreFactCommand.ToolRemember(tenant, user, "Water", "general",
                source.getThreadId(), null, 0.9, OriginAuthor.USER, source.getId(), 0,
                SUPERSEDES, "Tea", change.operationId());
        assertThat(memory.storeFact(collision)).isEqualTo(new InvalidInput("operation_payload_mismatch"));
        verify(encoder).encode("Coffee");
        assertThat(active()).containsExactly(next);
        assertThat(corrections.findAllByOriginalFactIdAndTenantIdAndUserId(old.getId(), tenant, user,
                PageRequest.of(0, 10))).singleElement().satisfies(link -> {
            assertThat(link.getNewFactId()).isEqualTo(next.getId());
            assertThat(link.getOriginalContent()).isEqualTo("Tea");
            assertThat(link.getNewContent()).isEqualTo("Coffee");
        });
    }

    @Test
    void rollbackKeepsOriginalVectorAndDiscardsImportCorrectionAndOperation() {
        var old = store("Tea");
        var change = tool("Coffee", SUPERSEDES, "Tea", null);
        transaction.executeWithoutResult(status -> {
            assertThat(load(entry("Water", null)).imported()).isOne();
            assertThat(memory.storeFact(change, null, java.util.Map.of(old.getId(), old.getVersion()))).isInstanceOf(Superseded.class);
            assertThat(vectors.existsById(old.getId())).isFalse();
            assertThat(active()).extracting(UserFact::getContent).containsExactlyInAnyOrder("Water", "Coffee");
            status.setRollbackOnly();
        });
        assertThat(active()).containsExactly(old);
        assertThat(vectors.existsById(old.getId())).isTrue();
        assertThat(ledger.findOutcome(change.operationId(), tenant, user)).isEmpty();
        assertThat(corrections.findAllByOriginalFactIdAndTenantIdAndUserId(old.getId(), tenant, user,
                PageRequest.of(0, 10))).isEmpty();
        verify(encoder, never()).encodeBatch(anyList());
        verify(encoder, never()).encode("Coffee");
    }

    @Test
    void userCorrectionAndInaccessibleTargetsCannotBeSuperseded() {
        var fact = store("Tea");
        assertThat(memory.updateFact(tenant, user, fact.getId(), "Green tea", "general", fact.getVersion()))
                .isInstanceOf(Edited.class);
        assertThat(memory.storeFact(tool("Coffee", SUPERSEDES, "Green tea", null), null, java.util.Map.of(fact.getId(), facts.findById(fact.getId()).orElseThrow().getVersion())))
                .isInstanceOf(UserCorrectionProtected.class);
        assertThat(memory.storeFact(tool("Coffee", SUPERSEDES, " ", null))).isInstanceOf(InvalidInput.class);
        assertThat(memory.storeFact(tool("Coffee", SUPERSEDES, null, null))).isInstanceOf(InvalidInput.class);
        assertThat(memory.storeFact(tool("Coffee", SUPERSEDES, "missing", null))).isInstanceOf(NotFound.class);
        assertThat(memory.storeFact(tool("Coffee", SUPERSEDES, "Green tea", "missing")))
                .isInstanceOf(PolicyDenied.class);
        assertThat(active()).singleElement().satisfies(saved -> {
            assertThat(saved.getContent()).isEqualTo("Green tea");
            assertThat(saved.getLastModifiedBy()).isEqualTo(ActorType.USER);
            assertThat(vectors.findById(saved.getId()).orElseThrow().getFactVersion()).isEqualTo(saved.getVersion());
        });
    }

    @Test
    void supersessionOnlyMatchesFactsInTheRequestedProject() {
        var mine = projects.save(new Project(tenant, user, "Mine", null));
        var scoped = (Stored) memory.storeFact(tool("Tea", INDEPENDENT, null, mine.getId()));
        assertThat(memory.storeFact(tool("Coffee", SUPERSEDES, "Tea", null))).isInstanceOf(NotFound.class);
        var global = store("Tea");
        var change = (Superseded) memory.storeFact(tool("Coffee", SUPERSEDES, "Tea", mine.getId()), null, java.util.Map.of(scoped.fact().getId(), scoped.fact().getVersion()));
        assertThat(change.predecessorId()).isEqualTo(scoped.fact().getId());
        var replacement = facts.findById(change.successor().getId()).orElseThrow();
        assertThat(replacement.getProjectId()).isEqualTo(mine.getId());
        assertThat(active()).containsExactlyInAnyOrder(global, replacement);
        assertThat(vectors.existsById(global.getId())).isTrue();
    }

    @Test
    void replacementReusesExistingSuccessorAndKeepsItsIdentity() {
        var old = store("Tea");
        var existing = store("Coffee");
        var result = (Superseded) memory.storeFact(tool("Coffee", SUPERSEDES, "Tea", null), null, java.util.Map.of(old.getId(), old.getVersion()));
        assertThat(result.successor().getId()).isEqualTo(existing.getId());
        assertThat(result.predecessorId()).isEqualTo(old.getId());
        assertThat(active()).containsExactly(existing);
        assertThat(facts.findById(existing.getId()).orElseThrow().getOperationId()).isEqualTo(existing.getOperationId());
    }

    @Test
    void nonIntegerJsonVersionsCannotBeCoercedToTheSupportedFormat() {
        for (var version : List.of("1.5", "\"1\"", "null", "4294967297")) {
            String json = "{\"version\":" + version + ",\"facts\":[{\"content\":\"Tea\"}]}";
            assertThatThrownBy(() -> mapper.readValue(json, MemoryImportRequest.class))
                    .isInstanceOf(tools.jackson.core.JacksonException.class);
        }
    }

    @Test
    void unsupportedVersionsRejectTheWholeImportBeforeIndexing() {
        for (int version : List.of(0, 99)) {
            var result = memory.importFacts(tenant, user,
                    new MemoryImportRequest(version, tenant, List.of(entry("Tea", null))));
            assertThat(result.imported()).isZero();
            assertThat(result.skipped()).isZero();
            assertThat(result.failed()).isOne();
            assertThat(result.message()).containsIgnoringCase("unsupported");
        }
        assertThat(active()).isEmpty();
        verifyNoInteractions(encoder);
    }

    @Test
    void importDeduplicatesWithinEachAccessibleScopeAcrossBatches() {
        var a = projects.save(new Project(tenant, user, "First", null)).getId();
        var b = projects.save(new Project(tenant, user, "Second", null)).getId();
        var batch = new MemoryExportEntry[]{entry("Tea", null), entry("Tea", a), entry(" Tea ", b),
                entry("TEA", a), entry("tea", "missing")};
        var result = load(batch);
        assertThat(result.imported()).isEqualTo(3);
        assertThat(result.skipped()).isEqualTo(2);
        assertThat(result.failed()).isZero();
        assertThat(load(batch).skipped()).isEqualTo(5);
        assertThat(active()).extracting(UserFact::getProjectId).containsExactlyInAnyOrder(null, a, b);
        assertThat(vectors.findAllByTenantId(tenant)).extracting(MemoryFactVector::getFactId)
                .containsExactlyInAnyOrderElementsOf(active().stream().map(UserFact::getId).toList());
        verify(encoder).encodeBatch(List.of("Tea", "Tea", "Tea"));
        verify(encoder, times(1)).encodeBatch(anyList());
    }

    @Test
    void malformedEntriesDoNotAbortValidNeighborsOrDisappearAfterQuota() {
        configure("{\"maxFactsPerUser\":2}");
        var entries = java.util.Arrays.asList(entry("Tea", null), null, entry("tea", null),
                entry("Foreign", "missing"), entry("Coffee", null), entry("Water", null),
                null, entry("  ", null), entry("Juice", null));
        var result = memory.importFacts(tenant, user, new MemoryImportRequest(1, tenant, entries));
        assertThat(result.imported()).isEqualTo(2);
        assertThat(result.skipped()).isEqualTo(4);
        assertThat(result.failed()).isEqualTo(3);
        assertThat(result.imported() + result.skipped() + result.failed()).isEqualTo(entries.size());
        assertThat(active()).extracting(UserFact::getContent).containsExactlyInAnyOrder("Tea", "Coffee");
        verify(encoder).encodeBatch(List.of("Tea", "Coffee"));
        assertThat(vectors.findAllByTenantId(tenant)).hasSize(2);
    }

    @Test
    void quotaSkipsValidRemainder() {
        configure("{\"maxFactsPerUser\":1}");
        var result = load(entry("Tea", null), entry("Water", null));
        assertThat(result.imported()).isOne();
        assertThat(result.skipped()).isOne();
        assertThat(result.failed()).isZero();
        assertThat(result.message()).containsIgnoringCase("quota");
        assertThat(active()).extracting(UserFact::getContent).containsExactly("Tea");
        verify(encoder).encodeBatch(List.of("Tea"));
    }

    @Test
    void exportedJsonRestoresForgottenContentWithoutReactivatingTheOriginal() {
        var original = store("Tea");
        var exported = memory.exportFacts(tenant, user);
        assertThat(exported.version()).isOne();
        var request = mapper.readValue(mapper.writeValueAsString(exported), MemoryImportRequest.class);
        assertThat(memory.forgetById(tenant, user, original.getId(), original.getVersion()))
                .isInstanceOf(Forgotten.class);
        assertThat(memory.importFacts(tenant, user, request).imported()).isOne();
        assertThat(memory.importFacts(tenant, user, request).skipped()).isOne();
        assertThat(facts.findById(original.getId()).orElseThrow().isForgotten()).isTrue();
        assertThat(vectors.existsById(original.getId())).isFalse();
        assertThat(active()).singleElement().satisfies(restored -> {
            assertThat(restored.getId()).isNotEqualTo(original.getId());
            assertThat(restored.getContent()).isEqualTo(original.getContent());
            assertThat(restored.getExtractionMethod()).isEqualTo(ExtractionMethod.IMPORT);
            assertThat(vectors.existsById(restored.getId())).isTrue();
        });
        verify(encoder).encodeBatch(List.of("Tea"));
    }

    @Test
    void configuredQuotaAboveDefaultIncludesAllPersistedKeys() {
        configure("{\"maxFactsPerUser\":502}");
        jdbc.update("""
                insert into user_facts (id, tenant_id, user_id, content, category, source, forgotten,
                                        created_at, updated_at)
                select gen_random_uuid()::text, ?, ?, 'Tea ' || n, 'general', 'ai', false, now(), now()
                from generate_series(1, 501) n
                """, tenant, user);
        var entries = java.util.stream.IntStream.rangeClosed(1, 501)
                .mapToObj(n -> entry(" TEA " + n, null)).toList();
        var repeated = memory.importFacts(tenant, user, new MemoryImportRequest(1, tenant, entries));
        assertThat(repeated.skipped()).isEqualTo(501);
        assertThat(repeated.imported()).isZero();
        verifyNoInteractions(encoder);
        assertThat(load(entry("Coffee", null), entry("Water", null)).imported()).isOne();
        assertThat(memory.countActiveFacts(tenant, user)).isEqualTo(502);
        verify(encoder).encodeBatch(List.of("Coffee"));
    }

    @Test
    void databaseFailureAfterImportRollsBackFlushedFactsWithoutIndexing() {
        assertThatThrownBy(() -> transaction.executeWithoutResult(status -> {
            assertThat(load(entry("Tea", null)).imported()).isOne();
            facts.flush();
            jdbc.update("""
                    insert into user_facts (id, tenant_id, user_id, content, category, source, forgotten, created_at, updated_at)
                    select id, tenant_id, user_id, content, category, source, forgotten, created_at, updated_at
                    from user_facts where tenant_id = ? and user_id = ?
                    """,
                    tenant, user);
        })).isInstanceOf(DuplicateKeyException.class);
        assertThat(active()).isEmpty();
        assertThat(vectors.findAllByTenantId(tenant)).isEmpty();
        verifyNoInteractions(encoder);
    }

    @Test
    void invalidConversationReferenceDoesNotAbortTheBatch() {
        var invalid = new MemoryExportEntry("Coffee", "general", "user", null, "x".repeat(256), null, null);
        var result = load(invalid, entry("Tea", null));
        assertThat(result.failed()).isOne();
        assertThat(result.imported()).isOne();
        assertThat(active()).extracting(UserFact::getContent).containsExactly("Tea");
        verify(encoder).encodeBatch(List.of("Tea"));
    }

    @Test
    void boundedCandidatesIncludeOldTechnicalTermsAndExcludeForeignOrStaleVectors() {
        configure("{\"minRelevanceScore\":0.5}");
        var old = store("C++ firmware");
        jdbc.update("""
                insert into user_facts (id,tenant_id,user_id,content,category,source,forgotten,created_at,updated_at)
                select ? || n, ?, ?, 'item ' || n,'general','ai',false,now(),now()
                from generate_series(1, 700) n
                """, UUID.randomUUID().toString(), tenant, user);
        facts.save(new UserFact(tenant, addUser("other"), "C++ firmware foreign", "general", null, null, null));
        when(encoder.encode("C++")).thenReturn(new float[]{0, 1});
        assertThat(memory.retrieveForContext(tenant, user, null, "C++", 5, source.getThreadId()))
                .extracting(UserFact::getId).containsExactly(old.getId());
        verify(encoder).encode("C++");
        assertThat(vectors.findAllByTenantId(tenant)).hasSize(6);
        configure("{\"minRelevanceScore\":0.95}");
        jdbc.update("update memory_fact_vectors set embedding='[0,1]' where fact_id=?", old.getId());
        when(encoder.encode("device development")).thenReturn(new float[]{0, 1});
        assertThat(memory.retrieveForContext(tenant, user, null, "device development", 5, source.getThreadId()))
                .extracting(UserFact::getId).containsExactly(old.getId());
        jdbc.update("update memory_fact_vectors set model_id='other encoder' where fact_id=?", old.getId());
        assertThat(memory.retrieveForContext(tenant, user, null, "device development", 5, source.getThreadId()))
                .isEmpty();
        jdbc.update("update memory_fact_vectors set model_id='local',fact_version=0 where fact_id=?", old.getId());
        assertThat(memory.retrieveForContext(tenant, user, null, "device development", 5, source.getThreadId()))
                .isEmpty();
    }

    @Test
    void failedBatchYieldsToOlderUnattemptedWorkOnNextRecall() {
        configure("{\"minRelevanceScore\":0.5}");
        jdbc.update("""
                insert into user_facts (id,tenant_id,user_id,content,category,source,forgotten,created_at,updated_at)
                select ? || n, ?, ?, 'item ' || n,'general','ai',false,now(),now()
                from generate_series(1, 10) n
                """, UUID.randomUUID().toString(), tenant, user);
        when(encoder.encodeBatch(anyList())).thenThrow(new IllegalStateException("unavailable"));
        for (int expected : List.of(5, 10)) {
            memory.retrieveForContext(tenant, user, null, "item", 3, source.getThreadId());
            assertThat(jdbc.queryForObject("select count(*) from user_facts where tenant_id=? "
                    + "and index_attempt_at is not null", Integer.class, tenant)).isEqualTo(expected);
        }
        assertThat(vectors.findAllByTenantId(tenant)).isEmpty();
    }

    @Test
    void routedTextColumnWithInstalledExtensionAndNativeVectorsReturnTheSameFacts() {
        var target = store("Résumé C++");
        configure("{\"minRelevanceScore\":0.92}");
        when(encoder.encode("profile")).thenReturn(new float[]{1, 0});
        transaction.executeWithoutResult(status -> {
            for (String type : List.of("vector", "text")) {
                if ("text".equals(type)) {
                    jdbc.execute("alter table memory_fact_vectors alter column embedding type text using embedding::text");
                }
                assertThat(memory.retrieveForContext(tenant, user, null, "profile", 3, source.getThreadId()))
                        .extracting(UserFact::getId).containsExactly(target.getId());
                when(encoder.encode("Résumé")).thenReturn(new float[]{0, 1});
                assertThat(memory.retrieveForContext(tenant, user, null, "Résumé", 3, source.getThreadId()))
                        .extracting(UserFact::getId).containsExactly(target.getId());
            }
            status.setRollbackOnly();
        });
    }

    @Test
    void noVisibleFactsSkipEmbeddingEvenWhenAnotherUserHasMemory() {
        facts.save(new UserFact(tenant, addUser("other"), "Private note", "general", null, null, null));
        assertThat(memory.retrieveForContext(tenant, user, null, "note", 5, source.getThreadId())).isEmpty();
        verify(encoder, never()).encode(anyString());
    }

    @Test
    void overriddenMatchesCannotSaturateTheLexicalShortlist() {
        var project = projects.save(new Project(tenant, user, "Scoped", null));
        for (int n = 0; n < 34; n++) {
            String key = "field" + n;
            memory.storeFact(new StoreFactCommand.UserDirect(
                    tenant, user, "PostgreSQL Redis " + n, null, null, null, key, false));
            memory.storeFact(new StoreFactCommand.UserDirect(
                    tenant, user, "MariaDB " + n, null, project.getId(), null, key, false));
        }
        var valid = store("PostgreSQL");
        assertThat(memory.retrieveForContext(tenant, user, project.getId(),
                "PostgreSQL Redis", 1, source.getThreadId()))
                .extracting(UserFact::getId).containsExactly(valid.getId());
    }

    @Test
    void projectOverrideOutsideLexicalCandidatesSuppressesObsoleteGlobalValue() {
        var project = projects.save(new Project(tenant, user, "Mine", null));
        var old = store("PostgreSQL");
        var scoped = (Stored) memory.storeFact(tool("MariaDB", INDEPENDENT, null, project.getId()));
        jdbc.update("update user_facts set single_value_key='primary' where tenant_id=? and user_id=?", tenant, user);
        when(encoder.encode("PostgreSQL")).thenReturn(null);
        assertThat(memory.retrieveForContext(tenant, user, project.getId(), "PostgreSQL", 1, source.getThreadId()))
                .isEmpty();
        assertThat(memory.retrieveForContext(tenant, user, null, "PostgreSQL", 1, source.getThreadId()))
                .extracting(UserFact::getId).containsExactly(old.getId());
        jdbc.update("update user_facts set forgotten=true where id=?", scoped.fact().getId());
        assertThat(memory.retrieveForContext(tenant, user, project.getId(), "PostgreSQL", 1, source.getThreadId()))
                .extracting(UserFact::getId).containsExactly(old.getId());
    }

    @Test
    void persistentSelectionIsExplicitScopedVersionedAndIndependentOfQueryEncoding() {
        var project = projects.save(new Project(tenant, user, "Local", null));
        var global = (Stored) memory.storeFact(new StoreFactCommand.UserDirect(
                tenant, user, "Compact", "preference", null, null, "format", true));
        var local = (Stored) memory.storeFact(new StoreFactCommand.UserDirect(
                tenant, user, "Detailed", "preference", project.getId(), null, "format", true));
        var ordinary = store("Ordinary");
        assertThat(ordinary.isPersistentPreference()).isFalse();
        String thread = source.getThreadId();
        org.mockito.Mockito.clearInvocations(encoder);
        assertThat(memory.persistentPreferences(tenant, user, null, thread, 1))
                .extracting(UserFact::getId).containsExactly(global.fact().getId());
        assertThat(memory.persistentPreferences(tenant, user, project.getId(), thread, 1))
                .extracting(UserFact::getId).containsExactly(local.fact().getId());
        org.mockito.Mockito.verifyNoInteractions(encoder);
        var fact = global.fact();
        assertThat(memory.updateFact(tenant, user, fact.getId(), fact.getContent(), fact.getCategory(),
                fact.getVersion(), false, null)).isInstanceOf(MemoryOperationResult.Edited.class);
        assertThat(memory.persistentPreferences(tenant, user, null, thread, 1)).isEmpty();
        assertThat(memory.updateFact(tenant, user, fact.getId(), fact.getContent(), fact.getCategory(),
                fact.getVersion(), true, null)).isInstanceOf(MemoryOperationResult.VersionConflict.class);
    }

    @Test
    void uncalibratedSemanticLeadNeedsIntentionalSearchAndFreshToolPermission() {
        var original = store("Tea");
        String chat = source.getThreadId();
        when(encoder.encode("refreshments")).thenReturn(new float[]{0.4f, 0.9f});
        assertThat(memory.retrieveForContext(tenant, user, null, "refreshments", 5, chat)).isEmpty();
        verify(encoder, org.mockito.Mockito.never()).encode("refreshments");
        configure("{\"autoInjectionEnabled\":false,\"toolExposureEnabled\":true}");
        var lead = memory.search(tenant, user, null, "refreshments", chat);
        assertThat(lead.status()).isEqualTo(ai.evacortex.nyravio.memory.RecallResult.Status.POTENTIAL);
        assertThat(lead.facts()).isEmpty();
        configure("{\"autoInjectionEnabled\":false,\"toolExposureEnabled\":true,\"minRelevanceScore\":0.01}");
        assertThat(memory.search(tenant, user, null, "refreshments", chat).facts())
                .extracting(UserFact::getId).containsExactly(original.getId());
        configure("{\"toolExposureEnabled\":false}");
        assertThat(memory.search(tenant, user, null, "refreshments", chat).facts()).isEmpty();
        verify(encoder, org.mockito.Mockito.times(2)).encode("refreshments");
    }

    @Test
    void nativeTextAndFallbackAgreeOnScopedTiesAndTechnicalTokens() {
        var project = projects.save(new Project(tenant, user, "Workspace", null));
        String scope = project.getId();
        var thread = source.getThreadId();
        memory.storeFact(new StoreFactCommand.UserDirect(
                tenant, user, "Java 21", null, null, null, "runtime", false));
        memory.storeFact(new StoreFactCommand.UserDirect(
                tenant, user, "Java 25", null, scope, null, "runtime", false));
        for (String value : List.of("Résumé C++", "C# .NET", "JavaScript", "Spring Boot", "Среда PostgreSQL")) {
            store(value);
        }
        transaction.executeWithoutResult(status -> {
            for (String type : List.of("vector", "text")) {
                if ("text".equals(type)) {
                    jdbc.execute("alter table memory_fact_vectors alter column embedding type text using embedding::text");
                }
                for (double floor : List.of(0.0, 0.8)) {
                    configure("{\"minRelevanceScore\":" + floor + "}");
                    for (String query : List.of("Résumé", "Java", "C++", ".NET", "Среда", "profile")) {
                        var expected = fallback.retrieveForContext(tenant, user, scope, query, 3, thread);
                        assertThat(memory.retrieveForContext(tenant, user, scope, query, 3, thread))
                                .as("%s %s %s", type, floor, query).extracting(UserFact::getId)
                                .containsExactlyElementsOf(expected.stream().map(UserFact::getId).toList());
                    }
                }
            }
            status.setRollbackOnly();
        });
    }

    @Test
    void deletionRequiresUniqueScopeAndCurrentDispatchProof() {
        var statement = store("My workstation runs Linux");
        var chat = source.getThreadId();
        String key = UUID.randomUUID().toString();
        assertThat(memory.forgetByDescription(tenant, user, null, "Linux", key, chat))
                .isInstanceOf(NeedsClarification.class);
        assertThat(memory.forgetByDescription(tenant, user, null, statement.getContent(), key, chat))
                .isInstanceOf(NeedsClarification.class);
        var proof = java.util.Map.of(statement.getId(), statement.getVersion());
        assertThat(memory.forgetByDescription(tenant, user, null, statement.getContent(), key, chat, null, proof))
                .isInstanceOf(Forgotten.class);
        assertThat(active()).isEmpty();
        store("A second workstation");
        store("Third workstation");
        assertThat(memory.forgetByDescription(tenant, user, null, "workstation"))
                .isInstanceOf(NeedsClarification.class);
        assertThat(active()).hasSize(2);
    }

    @Test
    void duplicateSaturationCannotHideDistinctMatches() {
        var project = projects.save(new Project(tenant, user, "Scope", null)).getId();
        jdbc.update("""
                insert into user_facts (id,tenant_id,user_id,content,category,source,forgotten,created_at,updated_at)
                select ? || n, ?, ?, 'Résumé shared', 'general','ai',false,now(),now()
                from generate_series(1, 40) n
                """, UUID.randomUUID().toString(), tenant, user);
        store("Résumé");
        store("Résumé shared separate");
        String chat = source.getThreadId();
        transaction.executeWithoutResult(status -> {
            for (String type : List.of("vector", "text")) {
                if ("text".equals(type)) {
                    jdbc.execute("alter table memory_fact_vectors alter column embedding type text using embedding::text");
                }
                var expected = fallback.retrieveForContext(tenant, user, project, "Résumé shared", 3, chat);
                assertThat(expected).hasSize(3);
                assertThat(memory.retrieveForContext(tenant, user, project, "Résumé shared", 3, chat))
                        .extracting(UserFact::getId).containsExactlyElementsOf(expected.stream().map(UserFact::getId).toList());
            }
            status.setRollbackOnly();
        });
    }
}
