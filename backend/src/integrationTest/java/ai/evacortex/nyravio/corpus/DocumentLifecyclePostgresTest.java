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
package ai.evacortex.nyravio.corpus;

import ai.evacortex.nyravio.llm.PipelineRequestKeys;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.doThrow;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ai.evacortex.nyravio.PostgresIntegrationTestBase;
import ai.evacortex.nyravio.embedding.EmbeddingAdapter;
import ai.evacortex.nyravio.embedding.EmbeddingAdapterResolver;
import ai.evacortex.nyravio.embedding.EmbeddingProperties;
import ai.evacortex.nyravio.embedding.VectorSerializer;
import ai.evacortex.nyravio.identity.Role;
import ai.evacortex.nyravio.context.ContextEnginePipelineStage;
import ai.evacortex.nyravio.llm.ChatCompletionRequest;
import ai.evacortex.nyravio.chat.ChatThread;
import ai.evacortex.nyravio.chat.ChatMessage;
import ai.evacortex.nyravio.chat.MessageRole;
import ai.evacortex.nyravio.chat.ThreadRepository;
import ai.evacortex.nyravio.memory.MemoryFactVectorRepository;
import ai.evacortex.nyravio.memory.MemoryVectorService;
import ai.evacortex.nyravio.memory.UserFact;
import ai.evacortex.nyravio.memory.UserFactRepository;
import ai.evacortex.nyravio.llm.LlmRole;
import ai.evacortex.nyravio.llm.MessageEntry;
import ai.evacortex.nyravio.llm.OpenAiAdapter;
import ai.evacortex.nyravio.llm.PromptPipeline;
import ai.evacortex.nyravio.llm.ProviderRoute;
import ai.evacortex.nyravio.llm.RequestMetadata;
import ai.evacortex.nyravio.model.ModelRepository;
import ai.evacortex.nyravio.model.RegisteredModel;
import ai.evacortex.nyravio.project.Project;
import ai.evacortex.nyravio.project.ProjectAccessPolicy;
import ai.evacortex.nyravio.project.ProjectRepository;
import ai.evacortex.nyravio.project.ProjectMember;
import ai.evacortex.nyravio.project.ProjectMemberRepository;
import ai.evacortex.nyravio.project.ProjectNotFoundException;
import ai.evacortex.nyravio.project.ProjectService;
import ai.evacortex.nyravio.tenant.TenantContext;
import ai.evacortex.nyravio.upload.FileIngestionStatus;
import ai.evacortex.nyravio.upload.FileNotFoundException;
import ai.evacortex.nyravio.upload.FileUpload;
import ai.evacortex.nyravio.upload.FileUploadRepository;
import ai.evacortex.nyravio.upload.FileUploadService;
import ai.evacortex.nyravio.upload.FileUploadStatus;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@TestPropertySource(properties = {
        // Cached application contexts share a database. Their schedulers must not claim these jobs.
        "spring.flyway.default-schema=document_lifecycle",
        "spring.datasource.hikari.connection-init-sql=SET search_path TO document_lifecycle, public",
        "nyravio.ingestion.extract-initial-delay-ms=3600000",
        "nyravio.ingestion.bridge-initial-delay-ms=3600000",
        "nyravio.ingestion.ingest-initial-delay-ms=3600000"
})
class DocumentLifecyclePostgresTest extends PostgresIntegrationTestBase {
    @Autowired private JdbcTemplate jdbc;
    @Autowired private CorpusRepository corpora;
    @Autowired private CorpusBindingRepository bindings;
    @Autowired private ProjectRepository projects;
    @Autowired private ProjectService projectService;
    @Autowired private ThreadRepository threads;
    @Autowired private UserFactRepository facts;
    @Autowired private MemoryFactVectorRepository factVectors;
    @Autowired private MemoryVectorService memoryVectors;
    @MockitoSpyBean private ProjectMemberRepository members;
    @Autowired private FileUploadRepository files;
    @Autowired private ParseJobRepository parseJobs;
    @Autowired private IngestJobRepository ingestJobs;
    @Autowired private DocumentChunkRepository chunks;
    @MockitoSpyBean private VectorIndex pgvector;
    @Autowired private VectorSearchService search;
    @Autowired private DocumentCitationService citations;
    @Autowired private CorpusService corpusService;
    @Autowired private FileUploadService uploads;
    @Autowired private IngestStage ingest;
    @Autowired private ProjectAccessPolicy projectAccess;
    @Autowired private CorpusAccessPolicy corpusAccess;
    @Autowired private EmbeddingProperties embeddingProperties;
    @Autowired private KnowledgeRetrievalProperties retrievalProperties;
    @Autowired private KnowledgeRetrievalModeResolver modeResolver;
    @Autowired private ContextEnginePipelineStage contextStage;
    @Autowired private ModelRepository models;
    @Autowired private tools.jackson.databind.ObjectMapper objectMapper;
    @Autowired private LexicalDocumentSearch lexicalSearch;
    @Autowired private PlatformTransactionManager transactionManager;
    @MockitoBean private EmbeddingAdapterResolver embeddings;

    private String tenant;
    private String user;
    private float[] vector;
    private EmbeddingAdapter adapter;

    @BeforeEach
    void setup() {
        assertThat(jdbc.queryForObject("select current_schema()", String.class)).isEqualTo("document_lifecycle");
        tenant = "retrieval-" + UUID.randomUUID();
        TenantContext.set(tenant);
        user = UUID.randomUUID().toString();
        jdbc.update("INSERT INTO tenants (id, display_name) VALUES (?, ?)", tenant, "Retrieval");
        jdbc.update("""
                INSERT INTO users (id, tenant_id, email, display_name, password_hash, role)
                VALUES (?, ?, ?, 'User', 'test-hash', 'USER')
                """, user, tenant, user + "@example.test");
        vector = new float[embeddingProperties.dimensions()];
        vector[0] = 1;
        adapter = mock(EmbeddingAdapter.class);
        when(embeddings.resolve(tenant)).thenReturn(Optional.of(adapter));
        when(adapter.encode(org.mockito.ArgumentMatchers.anyString(), org.mockito.ArgumentMatchers.anyLong(),
                org.mockito.ArgumentMatchers.any())).thenAnswer(invocation -> adapter.encode(invocation.<String>getArgument(0)));
        when(adapter.compatibilityKey()).thenReturn("test-embedding-v1");
        when(adapter.dimensions()).thenReturn(vector.length);
        when(adapter.encode("query")).thenReturn(vector);
    }

    @AfterEach
    void clearTenantContext() {
        TenantContext.clear();
    }

    private UserFact indexedFact(String content, String projectId) {
        var fact = facts.save(new UserFact(tenant, user, content, "uncategorized", null, projectId, null));
        when(adapter.encode(content)).thenReturn(vector);
        when(adapter.modelId()).thenReturn("test");
        memoryVectors.indexFact(fact);
        assertThat(factVectors.existsById(fact.getId())).isTrue();
        return fact;
    }

    @Autowired private ai.evacortex.nyravio.memory.PersonalMemoryService memory;
    @Autowired private ai.evacortex.nyravio.memory.UnavailableMemories unavailable;

    @Test
    void archivedGrantCanBeWithdrawnAndUnavailableFactsExposeOnlyAggregate() {
        var page = org.springframework.data.domain.PageRequest.of(0, 10);
        String owner = participant("USER");
        String admin = participant("ADMIN");
        String id = projects.save(new Project(tenant, owner, "Expedition", null)).getId();
        var membership = members.save(new ProjectMember(id, user));
        var personal = privateCorpus();
        var fact = indexedFact("Classified forecast", id);
        indexedFact("Independent", null);
        corpusService.createBinding(tenant, user, Role.USER, id, personal.getId());
        corpusService.setProjectUse(tenant, user, id, personal.getId(), true);
        projectService.requestDeletion(id, tenant, owner);
        personal.setEnabled(false);
        corpora.saveAndFlush(personal);
        assertThat(projectService.archived(tenant, user, page)).extracting(ProjectService.Listing::id).containsExactly(id);
        assertThat(projectService.archived(tenant, admin, page)).isEmpty();
        assertThat(projectService.pendingDeletion(tenant, admin, Role.ADMIN, page)).hasSize(1);
        assertThatThrownBy(() -> projectService.pendingDeletion(tenant, user, Role.USER, page))
                .isInstanceOf(RuntimeException.class);
        assertThat(corpusService.grants(tenant, user, personal.getId(), page))
                .extracting(ProjectGrantView::getId).containsExactly(id);
        assertThatThrownBy(() -> corpusService.grants(tenant, owner, personal.getId(), page))
                .isInstanceOf(ai.evacortex.nyravio.error.EntityNotFoundException.class);
        corpusService.setProjectUse(tenant, user, id, personal.getId(), false);
        projectService.restoreProject(id, tenant, owner);
        personal.setEnabled(true);
        corpora.saveAndFlush(personal);
        assertThat(projectService.pendingDeletion(tenant, admin, Role.ADMIN, page)).isEmpty();
        assertThat(corpusService.grants(tenant, user, personal.getId(), page)).isEmpty();
        assertThat(unavailable.review(tenant, user).count()).isZero();
        members.delete(membership);
        var hidden = unavailable.review(tenant, user);
        assertThat(hidden.count()).isOne();
        assertThat(objectMapper.writeValueAsString(hidden))
                .doesNotContain("Classified", id, fact.getId(), "Independent", "createdAt", "version");
        assertThat(unavailable.review(tenant, admin).count()).isZero();
    }

    @Test
    void failedVerificationAndRollbackLeaveTheEntireGroupAvailableForOneConcurrentRemoval() throws Exception {
        var owner = participant("USER");
        var project = projects.save(new Project(tenant, owner, "Project", null)).getId();
        var fact = indexedFact("private", project);
        var token = unavailable.review(tenant, user).confirmation();
        doThrow(new IllegalStateException("membership failure")).when(members)
                .findAllByProjectIdInAndUserIdIn(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any());
        assertThatThrownBy(() -> unavailable.forget(tenant, user, token)).hasMessageContaining("membership failure");
        org.mockito.Mockito.reset(members);
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            assertThat(unavailable.forget(tenant, user, token)).isOne();
            status.setRollbackOnly();
        });
        assertThat(factVectors.existsById(fact.getId())).isTrue();
        assertThat(unavailable.review(tenant, user).count()).isOne();
        assertThat(jdbc.queryForObject("select count(*) from memory_operation_outcomes where tenant_id = ?",
                Integer.class, tenant)).isZero();
        var barrier = new java.util.concurrent.CyclicBarrier(2);
        java.util.concurrent.Callable<Integer> remove = () -> {
            TenantContext.set(tenant);
            try {
                barrier.await(10, java.util.concurrent.TimeUnit.SECONDS);
                return unavailable.forget(tenant, user, token);
            } finally {
                TenantContext.clear();
            }
        };
        try (var executor = java.util.concurrent.Executors.newFixedThreadPool(2)) {
            var left = executor.submit(remove);
            var right = executor.submit(remove);
            assertThat(left.get(15, java.util.concurrent.TimeUnit.SECONDS)).isOne();
            assertThat(right.get(15, java.util.concurrent.TimeUnit.SECONDS)).isOne();
        }
        assertThat(factVectors.existsById(fact.getId())).isFalse();
        assertThat(jdbc.queryForObject("select count(*) from audit_log where tenant_id = ? and action = 'FACT_BATCH_FORGOTTEN'",
                Integer.class, tenant)).isOne();
    }

    @Test
    void confirmationBindsOwnerMembershipAndVersionsAndReplaysOnlyTheOriginalOutcome() {
        var owner = participant("USER");
        var a = projects.save(new Project(tenant, owner, "A", null)).getId();
        var b = projects.save(new Project(tenant, owner, "B", null)).getId();
        var c = projects.save(new Project(tenant, owner, "C", null)).getId();
        var first = indexedFact("first", a);
        var second = indexedFact("second", b);
        var global = indexedFact("global", null);
        var accessible = indexedFact("accessible", projects.save(new Project(tenant, user, "Owned", null)).getId());
        var other = facts.save(new UserFact(tenant, owner, "other", "general", null, b, null));
        var original = unavailable.review(tenant, user);
        assertThat(original.count()).isEqualTo(2);
        assertThat(memory.forgetById(tenant, user, first.getId())).isFalse();
        assertThat(memory.batchForgetLegacy(tenant, user, List.of(second.getId()))).isZero();
        members.save(new ProjectMember(a, user));
        var third = indexedFact("third", c);
        var sameCount = unavailable.review(tenant, user);
        assertThat(sameCount.count()).isEqualTo(2);
        reject(original.confirmation());
        jdbc.update("update user_facts set version = version + 1 where id = ?", second.getId());
        reject(sameCount.confirmation());
        var token = unavailable.review(tenant, user).confirmation();
        assertThatThrownBy(() -> unavailable.forget(tenant, owner, token))
                .isInstanceOf(ai.evacortex.nyravio.error.ConflictException.class);
        assertThat(factVectors.existsById(second.getId())).isTrue();
        assertThat(unavailable.forget(tenant, user, token)).isEqualTo(2);
        var added = indexedFact("added", c);
        assertThat(unavailable.forget(tenant, user, token)).isEqualTo(2);
        assertThat(unavailable.review(tenant, user).count()).isOne();
        members.save(new ProjectMember(b, user));
        for (var fact : List.of(second, third)) {
            memoryVectors.indexFact(fact);
            assertThat(facts.findById(fact.getId()).orElseThrow().isForgotten()).isTrue();
            assertThat(factVectors.existsById(fact.getId())).isFalse();
        }
        for (var fact : List.of(first, global, accessible, added, other)) {
            assertThat(facts.findById(fact.getId()).orElseThrow().isForgotten()).isFalse();
        }
        assertThat(jdbc.queryForObject("select count(*) from memory_operation_outcomes where tenant_id = ?",
                Integer.class, tenant)).isOne();
    }

    private void reject(String token) {
        assertThatThrownBy(() -> unavailable.forget(tenant, user, token))
                .isInstanceOf(ai.evacortex.nyravio.error.ConflictException.class);
    }

    @Test
    void hardDeleteWithdrawsProjectContentWithoutPromotingItToPersonalScope() {
        String id = projects.save(new Project(tenant, user, "Project", null)).getId();
        var member = members.save(new ProjectMember(id, user));
        var thread = threads.save(new ChatThread(tenant, user, "Chat", id, null, null));
        var fact = indexedFact("Scoped", id);
        var global = indexedFact("Global", null);
        var corpus = corpora.save(new Corpus(tenant, user, id, "Docs", null, CorpusScope.PROJECT_PRIVATE));
        var chunk = indexedDocument(corpus);
        var binding = bindings.save(new CorpusBinding(tenant, id, privateCorpus().getId(), user));

        assertThatThrownBy(() -> projectService.deleteProject(id, tenant, user, Role.USER))
                .isInstanceOf(ProjectNotFoundException.class);
        assertThatThrownBy(() -> projectService.deleteProject(id, "foreign", user, Role.ADMIN))
                .isInstanceOf(ProjectNotFoundException.class);
        assertThat(threads.findById(thread.getId()).orElseThrow().getProjectId()).isEqualTo(id);
        String admin = participant("ADMIN");
        assertThatThrownBy(() -> projectService.deleteProject(id, tenant, admin, Role.ADMIN))
                .isInstanceOf(ProjectNotFoundException.class);
        projectService.requestDeletion(id, tenant, user);
        assertThatThrownBy(() -> projectService.deleteProject(id, tenant, user, Role.ADMIN))
                .isInstanceOf(ProjectNotFoundException.class);
        projectService.deleteProject(id, tenant, admin, Role.ADMIN);
        assertThat(projects.existsById(id)).isFalse();
        assertThat(members.existsById(member.getId())).isFalse();
        assertThat(bindings.existsById(binding.getId())).isFalse();
        assertThat(threads.findById(thread.getId()).orElseThrow().getProjectId()).isEqualTo(id);
        assertThat(threads.findByIdAndTenantIdAndOwnerId(thread.getId(), tenant, user)).isEmpty();
        assertThat(corpora.findById(binding.getCorpusId())).isPresent();
        var retained = corpora.findById(corpus.getId()).orElseThrow();
        assertThat(retained.getScope()).isEqualTo(CorpusScope.PROJECT_PRIVATE);
        assertThat(retained.isEnabled()).isFalse();
        assertThat(retained.getOwnerId()).isEqualTo(user);
        assertThat(retained.getProjectId()).isNull();
        assertThat(chunks.existsById(chunk.getId())).isFalse();
        assertThat(search.search(tenant, user, "query", corpus.getId(), 10)).isEmpty();
        assertThat(files.findById(chunk.getFileId()).orElseThrow().getDeletedAt()).isNotNull();
        assertThat(facts.findById(fact.getId()).orElseThrow().isForgotten()).isTrue();
        assertThat(facts.findById(global.getId()).orElseThrow().isForgotten()).isFalse();
        assertThat(factVectors.existsById(global.getId())).isTrue();
        assertThat(factVectors.existsById(fact.getId())).isFalse();
        // A delayed embedding result for the former project must not republish a forgotten fact.
        memoryVectors.indexFact(fact);
        assertThat(factVectors.existsById(fact.getId())).isFalse();
        assertThatThrownBy(() -> projectService.deleteProject(id, tenant, "admin", Role.ADMIN))
                .isInstanceOf(ProjectNotFoundException.class);
    }

    @Test
    void membershipFailureRollsBackAllPriorProjectCleanup() {
        String id = projects.save(new Project(tenant, user, "Project", null)).getId();
        var thread = threads.save(new ChatThread(tenant, user, "Chat", id, null, null));
        var fact = indexedFact("Scoped", id);
        var corpus = corpora.save(new Corpus(tenant, user, id, "Docs", null, CorpusScope.PROJECT_PRIVATE));
        String admin = participant("SYSTEM_ADMIN");
        projectService.requestDeletion(id, tenant, user);
        doThrow(new IllegalStateException("membership failure")).when(members).deleteAllByProjectId(id);

        assertThatThrownBy(() -> projectService.deleteProject(id, tenant, admin, Role.SYSTEM_ADMIN))
                .isInstanceOf(IllegalStateException.class).hasMessage("membership failure");
        assertThat(projects.existsById(id)).isTrue();
        assertThat(threads.findById(thread.getId()).orElseThrow().getProjectId()).isEqualTo(id);
        assertThat(facts.findById(fact.getId()).orElseThrow().isForgotten()).isFalse();
        assertThat(factVectors.existsById(fact.getId())).isTrue();
        var restored = corpora.findById(corpus.getId()).orElseThrow();
        assertThat(restored.getProjectId()).isEqualTo(id);
        assertThat(restored.getScope()).isEqualTo(CorpusScope.PROJECT_PRIVATE);
        org.mockito.Mockito.reset(members);
        projectService.deleteProject(id, tenant, admin, Role.SYSTEM_ADMIN);
        assertThat(projects.existsById(id)).isFalse();
    }

    @Test
    void simultaneousProjectDeletionsHaveOneWinner() throws Exception {
        String id = projects.save(new Project(tenant, user, "Project", null)).getId();
        projectService.requestDeletion(id, tenant, user);
        String admin = participant("ADMIN");
        var barrier = new CyclicBarrier(2);
        Callable<Boolean> delete = inTenant(() -> {
            barrier.await(10, TimeUnit.SECONDS);
            try {
                projectService.deleteProject(id, tenant, admin, Role.ADMIN);
                return true;
            } catch (ProjectNotFoundException missing) {
                return false;
            }
        });
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            var first = pool.submit(delete);
            var second = pool.submit(delete);
            assertThat(first.get(15, TimeUnit.SECONDS)).isNotEqualTo(second.get(15, TimeUnit.SECONDS));
        }
        assertThat(projects.existsById(id)).isFalse();
    }

    @Test
    void historicalCitationChecksItsExactSourceAndCurrentFileAccess() {
        Corpus corpus = privateCorpus();
        DocumentChunk chunk = indexedDocument(corpus);
        chunk.setSourceProvenance("extraction-version", 10);
        chunks.saveAndFlush(chunk);
        var locator = new DocumentCitationLocator(tenant, user, null,
                corpus.getId(), chunk.getFileId(), "extraction-version", 10, 17);
        assertThat(search.openCitation(locator)).get()
                .extracting(VectorSearchService.CitationExcerpt::text).isEqualTo("Example");
        var hit = new VectorSearchResult(chunk.getId(), chunk.getFileId(), corpus.getId(), 0,
                "Example", null, null, null, null, null, "extraction-version", 10);
        String token = citations.link(tenant, user, null, hit).substring(DocumentCitationService.PATH.length());
        assertThat(citations.open(token, tenant, user)).get()
                .extracting(VectorSearchService.CitationExcerpt::text).isEqualTo("Example");
        var refs = List.of(new ai.evacortex.nyravio.llm.ResponseProvenance.Document(
                chunk.getId(), "extraction-version", 7, List.of(1, 2), true));
        assertThat(citations.sources(tenant, user, null, refs)).singleElement()
                .extracting(DocumentCitationService.Source::path).isEqualTo(DocumentCitationService.PATH + token);
        assertThat(citations.sources(tenant, UUID.randomUUID().toString(), null, refs)).isEmpty();
        var wrongUser = new DocumentCitationLocator(tenant, UUID.randomUUID().toString(), null,
                corpus.getId(), chunk.getFileId(), "extraction-version", 10, 17);
        assertThat(search.openCitation(wrongUser)).isEmpty();
        var invalidRange = new DocumentCitationLocator(tenant, user, null,
                corpus.getId(), chunk.getFileId(), "extraction-version", 10, 99);
        assertThat(search.openCitation(invalidRange)).isEmpty();
        uploads.softDelete(chunk.getFileId(), tenant, user);
        assertThat(search.openCitation(locator)).isEmpty();
        assertThat(citations.open(token, tenant, user)).isEmpty();
        assertThat(citations.sources(tenant, user, null, refs)).isEmpty();
    }
    @Autowired private ai.evacortex.nyravio.llm.ManagedConversationHistoryService managed;
    @Autowired private ai.evacortex.nyravio.chat.MessageRepository chatMessages;
    @Autowired private ai.evacortex.nyravio.artifact.ArtifactService canvas;

    @Test
    void recheckDerivedHistoryAtTheWireBoundary() throws Exception {
        verifyDerivedWithdrawal(null);
    }

    @Test
    void recheckSelectedCanvasAtTheWireBoundary() throws Exception {
        verifyDerivedWithdrawal("2");
    }

    @Test
    void recheckHistoricalCanvasAtTheWireBoundary() throws Exception {
        verifyDerivedWithdrawal("1");
    }

    private void verifyDerivedWithdrawal(String version) throws Exception {
        String reader = participant("USER");
        String target = projects.save(new Project(tenant, reader, "Expedition", null)).getId();
        members.save(new ProjectMember(target, user));
        Corpus source = privateCorpus();
        String marker = "GLACIER-539";
        var chunk = indexedDocument(source, marker, "test-embedding-v1", vector);
        chunk.setSourceProvenance("edition", 0);
        chunks.saveAndFlush(chunk);
        corpusService.createBinding(tenant, user, Role.USER, target, source.getId());
        corpusService.setProjectUse(tenant, user, target, source.getId(), true);
        var thread = threads.save(new ChatThread(tenant, reader, "Notes", target, null, null));
        String id = thread.getId();
        var question = chatMessages.save(new ChatMessage(id, tenant, MessageRole.USER, "question", "text"));
        var answer = new ChatMessage(id, tenant, MessageRole.ASSISTANT, version == null ? marker : "Done", "text");
        answer.setParentMessageId(question.getId());
        answer.setMetadata(objectMapper.writeValueAsString(java.util.Map.of("privateReferences",
                new ai.evacortex.nyravio.llm.ResponseProvenance.References(target,
                        List.of(new ai.evacortex.nyravio.llm.ResponseProvenance.Document(
                                chunk.getId(), "edition", 7, List.of(1), true)), List.of()))));
        chatMessages.save(answer);
        thread.setActiveHeadMessageId(answer.getId());
        threads.saveAndFlush(thread);
        String handle = UUID.randomUUID().toString();
        if (version != null) {
            var base = canvas.saveGenerated(id, tenant, reader, answer.getId(), handle,
                    "notes", "formatted_document", "Notes", "markdown", marker);
            canvas.saveEdit(base, reader, marker + " revised");
        }
        var entries = managed.prepareTurn(id, tenant, reader, "continue", UUID.randomUUID().toString(),
                null, null, answer.getId(), List.of(), version == null ? null : handle, version).messages();
        var route = new ProviderRoute(null, tenant, "derived");
        var pipeline = new PromptPipeline(List.of(contextStage, new DocumentEvidenceDispatchStage(search, modeResolver)));
        var request = new ChatCompletionRequest("provider-model", entries, true, null, null, null, null, null, null,
                new RequestMetadata(reader, target, "derived", Role.USER), java.util.Map.of());
        var assembled = pipeline.applyPreDispatch(request, route);
        var adapter = new OpenAiAdapter(objectMapper);
        var captured = new java.util.ArrayList<String>();
        var server = com.sun.net.httpserver.HttpServer.create(new java.net.InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            try (exchange) {
                captured.add(new String(exchange.getRequestBody().readAllBytes(), java.nio.charset.StandardCharsets.UTF_8));
                exchange.sendResponseHeaders(204, -1);
            }
        });
        server.start();
        try (var http = java.net.http.HttpClient.newHttpClient()) {
            for (var payload : List.of(assembled, assembled, request)) {
                var wire = adapter.translateRequest(pipeline.validateFinalRequest(payload, route), route);
                http.send(java.net.http.HttpRequest.newBuilder(java.net.URI.create("http://127.0.0.1:"
                                + server.getAddress().getPort())).POST(java.net.http.HttpRequest.BodyPublishers.ofString(wire))
                        .build(), java.net.http.HttpResponse.BodyHandlers.discarding());
                if (captured.size() == 1) corpusService.setProjectUse(tenant, user, target, source.getId(), false);
            }
        } finally {
            server.stop(0);
        }
        assertThat(captured.getFirst()).contains(marker);
        assertThat(captured.subList(1, captured.size())).allSatisfy(body ->
                assertThat(body).contains("continue").doesNotContain(marker));
    }


    @Test
    void finalDispatchDropsAlreadySelectedEvidenceWhenAnotherTransactionWithdrawsConsent() throws Exception {
        String reader = participant("USER");
        String target = projects.save(new Project(tenant, reader, "Expedition", null)).getId();
        members.save(new ProjectMember(target, user));
        Corpus source = privateCorpus();
        String marker = "Project reserve ALPINE-511";
        indexedDocument(source, marker, "test-embedding-v1", vector);
        corpusService.createBinding(tenant, user, Role.USER, target, source.getId());
        corpusService.setProjectUse(tenant, user, target, source.getId(), true);
        var request = new ChatCompletionRequest("provider-model",
                List.of(new MessageEntry(LlmRole.USER, "query", null, null)), true,
                null, null, null, null, null, null,
                new RequestMetadata(reader, target, "withdrawal", Role.USER), java.util.Map.of());
        var route = new ProviderRoute(null, tenant, "withdrawal");
        var pipeline = new PromptPipeline(List.of(contextStage, new DocumentEvidenceDispatchStage(search, modeResolver)));
        var assembled = pipeline.applyPreDispatch(request, route);
        var adapter = new OpenAiAdapter(objectMapper);
        assertThat(adapter.translateRequest(pipeline.validateFinalRequest(assembled, route), route)).contains(marker);
        try (var executor = java.util.concurrent.Executors.newSingleThreadExecutor()) {
            executor.submit(() -> {
                TenantContext.set(tenant);
                try {
                    corpusService.setProjectUse(tenant, user, target, source.getId(), false);
                } finally {
                    TenantContext.clear();
                }
            }).get(10, java.util.concurrent.TimeUnit.SECONDS);
        }
        assertThat(adapter.translateRequest(pipeline.validateFinalRequest(assembled, route), route))
                .contains("query").doesNotContain(marker, source.getName());
    }

    @Test
    void aSecondTenantWithMatchingProjectNameCannotResolveTheFirstTenantsSourcesOrHistory() {
        String first = tenant;
        String id = projects.save(new Project(first, user, "Expedition", null)).getId();
        Corpus source = privateCorpus();
        var chunk = indexedDocument(source);
        var thread = threads.save(new ChatThread(first, user, "Notes", id, null, null));
        String other = "second-" + UUID.randomUUID();
        jdbc.update("insert into tenants (id,display_name) values (?,?)", other, "Expedition");
        TenantContext.set(other);
        try {
            String outsider = UUID.randomUUID().toString();
            jdbc.update("insert into users (id,tenant_id,email,display_name,password_hash,role) values (?,?,?,?,?,?)",
                    outsider, other, outsider + "@example.test", "Admin", "test-hash", "ADMIN");
            var second = projects.save(new Project(other, outsider, "Expedition", null));
            assertThat(projectAccess.canAccess(other, outsider, second.getId())).isTrue();
            assertThat(projectAccess.canAccess(other, outsider, id)).isFalse();
            assertThat(threads.findByIdAndTenantIdAndOwnerId(thread.getId(), other, outsider)).isEmpty();
            assertThat(search.revalidateEvidence(other, outsider, second.getId(), java.util.Set.of(chunk.getId())))
                    .isEmpty();
            assertThatThrownBy(() -> corpusService.createBinding(other, outsider, Role.ADMIN,
                    second.getId(), source.getId())).isInstanceOf(ai.evacortex.nyravio.error.EntityNotFoundException.class);
            assertThat(bindings.findAllByProjectIdAndTenantId(second.getId(), other)).isEmpty();
        } finally {
            TenantContext.set(first);
        }
    }

    @Test
    void registeredModelCsvCapabilitiesKeepRetrievedDocumentInOutboundPayload() {
        Corpus corpus = privateCorpus();
        indexedDocument(corpus, "Quarterly risk reserve is 17 units.", "test-embedding-v1", vector);
        RegisteredModel model = new RegisteredModel(tenant, user, "Document model", "provider-model");
        model.setCapabilities("TEXT_INPUT,TEXT_OUTPUT,STREAMING,FUNCTION_CALLING");
        model = models.saveAndFlush(model);

        var request = new ChatCompletionRequest("provider-model",
                List.of(new MessageEntry(LlmRole.USER, "query", null, null)), true,
                null, null, null, null, null, null,
                new RequestMetadata(user, null, "retrieval-test", Role.USER),
                java.util.Map.of(PipelineRequestKeys.RESOLVED_MODEL_ID, model.getId()));
        var route = new ProviderRoute(null, tenant, "retrieval-test");
        var pipeline = new PromptPipeline(List.of(contextStage,
                new DocumentEvidenceDispatchStage(search, modeResolver)));
        var assembled = pipeline.applyPreDispatch(request, route);
        assertThat(assembled.messages()).anyMatch(message ->
                message.content() != null && message.content().contains("Quarterly risk reserve"));
        var validated = pipeline.validateFinalRequest(assembled, route);
        String payload = new OpenAiAdapter(objectMapper).translateRequest(validated, route);
        assertThat(payload).contains("Quarterly risk reserve is 17 units.");
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void bothDeletionPathsRemoveDocumentsAndSuppressOldIndexCandidates(boolean viaCollection) {
        Corpus corpus = privateCorpus();
        DocumentChunk chunk = indexedDocument(corpus);
        EmbeddedVectorIndex embedded = new EmbeddedVectorIndex(chunks, vector.length);
        embedded.initializeEmpty();
        try {
            // Keep this independent index copy stale deliberately.
            embedded.afterChunksStored(List.of(chunk));
            var embeddedSearch = new VectorSearchService(Runnable::run, embeddings, embedded,
                    corpora, bindings, projectAccess, corpusAccess, chunks, retrievalProperties, transactionManager, lexicalSearch);
            assertThat(search.search(tenant, user, "query", corpus.getId(), 10)).hasSize(1);
            assertThat(embeddedSearch.search(tenant, user, "query", corpus.getId(), 10)).hasSize(1);

            if (viaCollection) {
                corpusService.deleteFileFromCorpus(tenant, user, Role.USER, corpus.getId(), chunk.getFileId());
            } else {
                uploads.softDelete(chunk.getFileId(), tenant, user);
            }

            var file = files.findById(chunk.getFileId()).orElseThrow();
            assertThat(file.getStatus()).isEqualTo(FileUploadStatus.DELETED);
            assertThat(file.getCorpusId()).isNull();
            assertThat(parseJobs.findByFileId(file.getId())).isEmpty();
            assertThat(ingestJobs.findByFileId(file.getId())).isEmpty();
            assertThat(chunks.findById(chunk.getId())).isEmpty();
            assertThat(embedded.findSimilar(tenant, List.of(corpus.getId()), vector, "test-embedding-v1", 10)).hasSize(1);
            assertThat(embeddedSearch.search(tenant, user, "query", corpus.getId(), 10)).isEmpty();
            assertThat(search.search(tenant, user, "query", corpus.getId(), 10)).isEmpty();
        } finally {
            embedded.shutdown();
        }
    }

    @Test
    void rollingBackUploadDeletionRestoresTheDocumentJobsAndVector() {
        Corpus corpus = privateCorpus();
        DocumentChunk chunk = indexedDocument(corpus);
        String id = chunk.getFileId();
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            uploads.softDelete(id, tenant, user);
            assertThat(chunks.countByFileId(id)).isZero();
            assertThat(parseJobs.findByFileId(id)).isEmpty();
            assertThat(ingestJobs.findByFileId(id)).isEmpty();
            status.setRollbackOnly();
        });
        var restored = files.findById(id).orElseThrow();
        assertThat(restored.getStatus()).isEqualTo(FileUploadStatus.READY);
        assertThat(restored.getCorpusId()).isEqualTo(corpus.getId());
        assertThat(parseJobs.findByFileId(id)).isPresent();
        assertThat(ingestJobs.findByFileId(id)).isPresent();
        assertThat(search.search(tenant, user, "query", corpus.getId(), 10)).hasSize(1);
    }

    @Test
    void collectionProgressIncludesOffPageUploadsAndStopsAfterDeletion() {
        Corpus corpus = privateCorpus();
        var waiting = file(corpus, FileIngestionStatus.UPLOADED);
        file(corpus, FileIngestionStatus.FAILED);
        file(corpus, FileIngestionStatus.PARTIALLY_INDEXED);
        var initial = corpusService.getCorpusWithStats(tenant, user, Role.USER, corpus.getId());
        assertThat(initial.hasPendingFiles()).isTrue();
        assertThat(initial.fileCount()).isEqualTo(3);
        corpusService.deleteFileFromCorpus(tenant, user, Role.USER, corpus.getId(), waiting.getId());
        var complete = corpusService.getCorpusWithStats(tenant, user, Role.USER, corpus.getId());
        assertThat(complete.hasPendingFiles()).isFalse();
        assertThat(complete.fileCount()).isEqualTo(2);
    }

    @Test
    void deletingAnUploadCancelsPendingJobsAndRetainsEndpointRetrySemantics() {
        Corpus corpus = privateCorpus();
        var file = file(corpus, FileIngestionStatus.UPLOADED);
        String id = file.getId();
        parseJobs.save(new ParseJob(tenant, id));
        ingestJobs.save(new IngestJob(tenant, id, corpus.getId()));
        assertThatThrownBy(() -> uploads.softDelete(id, tenant, "other"))
                .isInstanceOf(FileNotFoundException.class);
        assertThatThrownBy(() -> uploads.softDelete(id, "other", user))
                .isInstanceOf(FileNotFoundException.class);
        assertThat(parseJobs.findByFileId(id)).isPresent();
        assertThat(ingestJobs.findByFileId(id)).isPresent();
        uploads.softDelete(id, tenant, user);
        assertThat(parseJobs.findByFileId(id)).isEmpty();
        assertThat(ingestJobs.findByFileId(id)).isEmpty();
        assertThatThrownBy(() -> uploads.softDelete(id, tenant, user))
                .isInstanceOf(FileNotFoundException.class);
        corpusService.deleteFileFromCorpus(tenant, user, Role.USER, corpus.getId(), id);
        assertThat(files.findById(id).orElseThrow().getStatus()).isEqualTo(FileUploadStatus.DELETED);
    }

    @Test
    void stalePgvectorRowsCannotReturnDetachedDisabledOrRevokedSources() {
        Project project = projects.save(new Project(tenant, user, "Project", null));
        Corpus corpus = privateCorpus();
        DocumentChunk chunk = indexedDocument(corpus);
        var binding = bindings.save(new CorpusBinding(tenant, project.getId(), corpus.getId(), user));
        assertThat(search.search(tenant, user, project.getId(), "query", corpus.getId(), 10)).hasSize(1);

        corpus.setEnabled(false);
        corpora.save(corpus);
        assertThat(search.search(tenant, user, project.getId(), "query", corpus.getId(), 10)).isEmpty();
        corpus.setEnabled(true);
        corpora.save(corpus);

        bindings.delete(binding);
        assertThat(search.search(tenant, user, project.getId(), "query", corpus.getId(), 10)).isEmpty();
        jdbc.update("UPDATE file_uploads SET corpus_id = NULL WHERE id = ?", chunk.getFileId());
        assertThat(pgvector.findSimilar(tenant, List.of(corpus.getId()), vector, "test-embedding-v1", 10)).isEmpty();
        assertThat(search.search(tenant, user, "query", corpus.getId(), 10)).isEmpty();
    }

    private String participant(String role) {
        String id = UUID.randomUUID().toString();
        jdbc.update("insert into users (id,tenant_id,email,display_name,password_hash,role) values (?,?,?,?,?,?)",
                id, tenant, id + "@example.test", "Participant", "test-hash", role);
        return id;
    }

    @Test
    void boundPersonalCollectionNeverInheritsTheCreatorsAuthority() {
        String reader = participant("USER");
        String target = projects.save(new Project(tenant, reader, "Target", null)).getId();
        members.save(new ProjectMember(target, user));
        Corpus source = privateCorpus();
        DocumentChunk chunk = indexedDocument(source);
        chunk.setSourceProvenance("edition", 0);
        chunks.saveAndFlush(chunk);
        var refs = List.of(new ai.evacortex.nyravio.llm.ResponseProvenance.Document(
                chunk.getId(), "edition", 7, List.of(1), true));
        bindings.save(new CorpusBinding(tenant, target, source.getId(), user));
        assertThat(search.search(tenant, user, target, "query", source.getId(), 10)).hasSize(1);
        assertThat(search.search(tenant, reader, target, "query", source.getId(), 10)).isEmpty();
        assertThat(search.resolveAccessibleCorpora(tenant, reader, target)).isEmpty();
        assertThat(corpusService.listBindings(tenant, reader, Role.USER, target)).isEmpty();
        assertThatThrownBy(() -> corpusService.setProjectUse(tenant, reader, target, source.getId(), true))
                .isInstanceOf(ai.evacortex.nyravio.error.EntityNotFoundException.class);
        corpusService.setProjectUse(tenant, user, target, source.getId(), true);
        assertThat(search.search(tenant, reader, target, "query", source.getId(), 10)).hasSize(1);
        assertThat(search.search(tenant, reader, "query", source.getId(), 10)).isEmpty();
        assertThat(corpusAccess.canWrite(source, reader, Role.USER)).isFalse();
        assertThat(citations.sources(tenant, reader, target, refs)).hasSize(1);
        assertThat(citations.sources(tenant, reader, target, refs, true)).isEmpty();
        assertThat(citations.sources(tenant, user, target, refs, true)).hasSize(1);
        corpusService.setProjectUse(tenant, user, target, source.getId(), false);
        assertThat(citations.currentEvidence(tenant, reader, target, java.util.Set.copyOf(refs))).isEmpty();
        assertThat(search.search(tenant, reader, target, "query", source.getId(), 10)).isEmpty();
    }

    @Test
    void bothProjectMembershipsMustBeCurrentForBoundKnowledge() {
        String reader = participant("USER");
        String target = projects.save(new Project(tenant, user, "Target", null)).getId();
        String source = projects.save(new Project(tenant, user, "Source", null)).getId();
        members.save(new ProjectMember(target, reader));
        var access = members.save(new ProjectMember(source, reader));
        Corpus corpus = corpora.save(new Corpus(tenant, user, source, "Shared", null, CorpusScope.PROJECT_PRIVATE));
        indexedDocument(corpus);
        bindings.save(new CorpusBinding(tenant, target, corpus.getId(), user));
        assertThat(search.search(tenant, reader, target, "query", corpus.getId(), 10)).hasSize(1);
        members.delete(access);
        assertThat(search.search(tenant, reader, target, "query", corpus.getId(), 10)).isEmpty();
    }

    @Test
    void administratorOutsideProjectCannotUseProjectKnowledge() {
        String admin = participant("ADMIN");
        String id = projects.save(new Project(tenant, user, "Target", null)).getId();
        Corpus corpus = corpora.save(new Corpus(tenant, user, id, "Shared", null, CorpusScope.PROJECT_PRIVATE));
        assertThat(corpusAccess.canRead(corpus, admin, Role.ADMIN)).isTrue();
        assertThat(corpusAccess.canWrite(corpus, admin, Role.ADMIN)).isFalse();
        assertThat(search.resolveAccessibleCorpora(tenant, admin, id)).isEmpty();
    }

    @Test
    void archivedKnowledgeIsUnavailableUntilRestored() {
        String id = projects.save(new Project(tenant, user, "Target", null)).getId();
        Corpus corpus = corpora.save(new Corpus(tenant, user, id, "Shared", null, CorpusScope.PROJECT_PRIVATE));
        projectService.updateProject(id, tenant, user, null, null, "{\"tools\":[]}", null);
        projectService.archiveProject(id, tenant, user);
        assertThat(search.resolveAccessibleCorpora(tenant, user, id)).isEmpty();
        assertThat(corpusAccess.canWrite(corpus, user, Role.USER)).isFalse();
        var restored = projectService.restoreProject(id, tenant, user);
        assertThat(restored.getSettings()).isEqualTo("{\"tools\":[]}");
        assertThat(search.resolveAccessibleCorpora(tenant, user, id)).containsExactly(corpus);
    }

    @Test
    void losingMembershipWithdrawsPrivateThreadFromOwnerLookups() {
        String id = projects.save(new Project(tenant, participant("USER"), "Target", null)).getId();
        var membership = members.save(new ProjectMember(id, user));
        var thread = threads.save(new ChatThread(tenant, user, "Chat", id, null, null));
        assertThat(threads.findByIdAndTenantIdAndOwnerId(thread.getId(), tenant, user)).isPresent();
        members.delete(membership);
        assertThat(threads.findByIdAndTenantIdAndOwnerId(thread.getId(), tenant, user)).isEmpty();
    }

    @Test
    void managementAndBoundSearchRecheckTheSourceProjectGrant() {
        Project source = projects.save(new Project(tenant, user, "Source", null));
        Project target = projects.save(new Project(tenant, user, "Target", null));
        Corpus corpus = corpora.save(new Corpus(tenant, null, source.getId(),
                "Project documents", null, CorpusScope.PROJECT_PRIVATE));
        indexedDocument(corpus);
        bindings.save(new CorpusBinding(tenant, target.getId(), corpus.getId(), user));

        assertThat(search.search(tenant, user, "query", corpus.getId(), 10)).isEmpty();
        assertThat(search.searchManagedCorpus(tenant, user, Role.USER, corpus.getId(), "query", 10).results()).hasSize(1);
        assertThat(search.search(tenant, user, target.getId(), "query", corpus.getId(), 10)).hasSize(1);

        String owner = UUID.randomUUID().toString();
        jdbc.update("""
                INSERT INTO users (id, tenant_id, email, display_name, password_hash, role)
                VALUES (?, ?, ?, 'New owner', 'test-hash', 'USER')
                """, owner, tenant, owner + "@example.test");
        jdbc.update("UPDATE projects SET owner_id = ? WHERE id = ?", owner, source.getId());

        org.assertj.core.api.Assertions.assertThatThrownBy(() ->
                search.searchManagedCorpus(tenant, user, Role.USER, corpus.getId(), "query", 10))
                .isInstanceOf(ai.evacortex.nyravio.error.EntityNotFoundException.class);
        assertThat(search.search(tenant, user, target.getId(), "query", corpus.getId(), 10)).isEmpty();
    }

    @Test
    void ingestionPersistsSearchablePgvectorEmbeddings() {
        Corpus corpus = privateCorpus();
        FileUpload file = file(corpus, FileIngestionStatus.PROCESSING);
        ParseJob parse = new ParseJob(tenant, file.getId());
        parse.markCompleted("A document with a persisted embedding.");
        parseJobs.save(parse);
        ingestJobs.save(new IngestJob(tenant, file.getId(), corpus.getId()));
        when(adapter.encodeBatch(anyList())).thenReturn(List.of(vector));

        assertThat(ingest.processBatch()).isEqualTo(1);

        assertThat(files.findById(file.getId()).orElseThrow().getIngestionStatus())
                .isEqualTo(FileIngestionStatus.INDEXED);
        assertThat(search.search(tenant, user, "query", corpus.getId(), 10))
                .singleElement().extracting(VectorSearchResult::fileId).isEqualTo(file.getId());
    }

    @Test
    void lateEmbeddingCompletionCannotRestoreDeletedSource() {
        Corpus corpus = privateCorpus();
        FileUpload file = file(corpus, FileIngestionStatus.PROCESSING);
        ParseJob parse = new ParseJob(tenant, file.getId());
        parse.markCompleted("The source was deleted during embedding.");
        parseJobs.save(parse);
        ingestJobs.save(new IngestJob(tenant, file.getId(), corpus.getId()));
        when(adapter.encodeBatch(anyList())).thenAnswer(invocation -> {
            uploads.softDelete(file.getId(), tenant, user);
            return List.of(vector);
        });

        assertThat(ingest.processBatch()).isZero();

        assertThat(files.findById(file.getId()).orElseThrow().getStatus())
                .isEqualTo(FileUploadStatus.DELETED);
        assertThat(ingestJobs.findByFileId(file.getId())).isEmpty();
        assertThat(chunks.countByFileId(file.getId())).isZero();
        assertThat(search.search(tenant, user, "query", corpus.getId(), 10)).isEmpty();
    }

    @Test
    void lexicalSearchSurvivesMissingFailingAndIncompatibleEncoders() {
        Corpus corpus = privateCorpus();
        var technical = indexedDocument(corpus, "Compare retryBudgetMicros before dispatch.", null, null);
        var legacy = indexedDocument(corpus, "Legacy retryBudgetMicros setting.", null, vector);
        var compatible = indexedDocument(corpus, "A compatible manual.", "test-embedding-v1", vector);
        var wrongSpace = indexedDocument(corpus, "An unrelated guide.", "another-space", vector);
        when(adapter.encode("retryBudgetMicros")).thenReturn(vector);

        var hybrid = search.searchWithMeta(tenant, user, null, "retryBudgetMicros", corpus.getId(), 10);
        assertThat(hybrid.status()).isEqualTo(VectorSearchResponse.SearchStatus.OK);
        assertThat(hybrid.results()).extracting(VectorSearchResult::chunkId)
                .containsExactlyInAnyOrder(technical.getId(), legacy.getId(), compatible.getId())
                .doesNotContain(wrongSpace.getId());
        assertThat(hybrid.results().stream().filter(h -> h.chunkId().equals(legacy.getId())).findFirst().orElseThrow())
                .satisfies(hit -> {
                    assertThat(hit.similarity()).isNull();
                    assertThat(hit.lexicalRank()).isPositive();
                });

        when(adapter.encode("retryBudgetMicros")).thenThrow(new IllegalStateException("encoder unavailable"));
        var degraded = search.searchWithMeta(tenant, user, null, "retryBudgetMicros", corpus.getId(), 10);
        assertThat(degraded.status()).isEqualTo(VectorSearchResponse.SearchStatus.PARTIAL);
        assertThat(degraded.diagnostic()).isEqualTo("dense_failed");
        assertThat(degraded.results()).hasSize(2);

        when(adapter.compatibilityKey()).thenReturn("incompatible");
        var incompatible = search.searchWithMeta(tenant, user, null, "retryBudgetMicros", corpus.getId(), 10);
        assertThat(incompatible.diagnostic()).isEqualTo("dense_incompatible");
        assertThat(incompatible.results()).hasSize(2);

        when(embeddings.resolve(tenant)).thenReturn(Optional.empty());
        var lexical = search.searchWithMeta(tenant, user, null, "retryBudgetMicros", corpus.getId(), 10);
        assertThat(lexical.status()).isEqualTo(VectorSearchResponse.SearchStatus.OK);
        assertThat(lexical.results()).hasSize(2).allMatch(hit -> hit.similarity() == null);
        verify(adapter, org.mockito.Mockito.times(2)).encode("retryBudgetMicros");
    }

    @Test
    void corpusDeletionWaitsForPublicationAndRemovesItsCommittedChunks() throws Exception {
        Corpus corpus = privateCorpus();
        FileUpload file = file(corpus, FileIngestionStatus.PROCESSING);
        ParseJob parse = new ParseJob(tenant, file.getId());
        parse.markCompleted("An in-flight publication.");
        parseJobs.save(parse);
        ingestJobs.save(new IngestJob(tenant, file.getId(), corpus.getId()));
        when(adapter.encodeBatch(anyList())).thenReturn(List.of(vector));
        CountDownLatch publishing = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        CountDownLatch deleting = new CountDownLatch(1);
        doAnswer(invocation -> {
            publishing.countDown();
            if (!release.await(10, TimeUnit.SECONDS)) {
                throw new IllegalStateException("Test did not release publication");
            }
            return null;
        }).when(pgvector).afterChunksStored(anyList());

        try (var workers = Executors.newVirtualThreadPerTaskExecutor()) {
            var ingestion = workers.submit(inTenant(ingest::processBatch));
            try {
                assertThat(publishing.await(10, TimeUnit.SECONDS)).isTrue();
                var deletion = workers.submit(inTenant(() -> {
                    deleting.countDown();
                    return corpusService.deleteCorpus(tenant, user, Role.USER, corpus.getId());
                }));
                assertThat(deleting.await(5, TimeUnit.SECONDS)).isTrue();
                assertThatThrownByTimeout(deletion);
                release.countDown();
                assertThat(ingestion.get(10, TimeUnit.SECONDS)).isEqualTo(1);
                assertThat(deletion.get(10, TimeUnit.SECONDS)).isTrue();
            } finally {
                release.countDown();
            }
        }
        assertThat(files.findById(file.getId()).orElseThrow().getCorpusId()).isNull();
        assertThat(chunks.countByFileId(file.getId())).isZero();
        assertThat(ingestJobs.findByFileId(file.getId())).isEmpty();
    }

    private static void assertThatThrownByTimeout(java.util.concurrent.Future<Boolean> deletion) {
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> deletion.get(200, TimeUnit.MILLISECONDS))
                .isInstanceOf(java.util.concurrent.TimeoutException.class);
    }

    private <T> Callable<T> inTenant(Callable<T> action) {
        return () -> {
            TenantContext.set(tenant);
            try {
                return action.call();
            } finally {
                TenantContext.clear();
            }
        };
    }

    @Test
    void compactTechnicalCorpusPreservesSemanticCoverageAndImprovesExactTermCoverage() {
        Corpus corpus = privateCorpus();
        float[] security = basis(0);
        float[] availability = basis(1);
        float[] vocabularyMismatch = basis(2);
        var tokenDoc = indexedDocument(corpus, "Rotate aged authentication tokens.", "test-embedding-v1", security);
        var rolloutDoc = indexedDocument(corpus, "Distribute traffic across healthy instances during upgrades.",
                "test-embedding-v1", availability);
        var fenceDoc = indexedDocument(corpus, "ERR_FENCE_271 signals an expired job generation.",
                "test-embedding-v1", vocabularyMismatch);
        var retryDoc = indexedDocument(corpus, "retryBudgetMicros defines the backoff allowance.",
                "test-embedding-v1", vocabularyMismatch);
        var exact = List.of(new BenchmarkQuery("ERR_FENCE_271", security, fenceDoc.getId()),
                new BenchmarkQuery("retryBudgetMicros", availability, retryDoc.getId()));
        var semantic = List.of(new BenchmarkQuery("Refresh stale credentials", security, tokenDoc.getId()),
                new BenchmarkQuery("Keep deployments online", availability, rolloutDoc.getId()));

        assertThat(coverage(corpus, exact))
                .containsExactly(0, 2);
        assertThat(coverage(corpus, semantic))
                .containsExactly(2, 2);

        when(adapter.encode("ERR_FENCE_271")).thenReturn(vocabularyMismatch);
        var first = search.searchWithMeta(tenant, user, null, "ERR_FENCE_271", corpus.getId(), 10);
        var second = search.searchWithMeta(tenant, user, null, "ERR_FENCE_271", corpus.getId(), 10);
        assertThat(first.results()).isEqualTo(second.results()).extracting(VectorSearchResult::chunkId)
                .doesNotHaveDuplicates().startsWith(fenceDoc.getId());
        assertThat(first.results().getFirst().fusionScore()).isGreaterThan(1.0 / 61);
    }

    private record BenchmarkQuery(String text, float[] vector, String expected) {}

    private List<Integer> coverage(Corpus corpus, List<BenchmarkQuery> queries) {
        int dense = 0;
        int hybrid = 0;
        for (BenchmarkQuery query : queries) {
            when(adapter.encode(query.text())).thenReturn(query.vector());
            var denseHits = pgvector.findSimilar(tenant, List.of(corpus.getId()), query.vector(), "test-embedding-v1", 2);
            var hybridHits = search.search(tenant, user, query.text(), corpus.getId(), 2);
            if (denseHits.stream().anyMatch(hit -> hit.similarity() >= 0.65
                    && hit.chunkId().equals(query.expected()))) {
                dense++;
            }
            if (hybridHits.stream().anyMatch(hit -> hit.chunkId().equals(query.expected()))) {
                hybrid++;
            }
        }
        System.out.printf("Document retrieval recall@2: dense=%d/%d hybrid=%d/%d%n",
                dense, queries.size(), hybrid, queries.size());
        return List.of(dense, hybrid);
    }

    private float[] basis(int i) {
        float[] values = new float[embeddingProperties.dimensions()];
        values[i] = 1;
        return values;
    }

    private Corpus privateCorpus() {
        return corpora.save(new Corpus(tenant, user, null, "Documents", null, CorpusScope.USER_PRIVATE));
    }

    private FileUpload file(Corpus corpus, FileIngestionStatus status) {
        FileUpload file = new FileUpload(UUID.randomUUID().toString(), tenant, user,
                "example.txt", "unused/example.txt", 12, "text/plain");
        file.assignToCorpus(corpus.getId());
        file.advanceIngestionStatus(status);
        return files.save(file);
    }

    private DocumentChunk indexedDocument(Corpus corpus) {
        return indexedDocument(corpus, "Example text", "test-embedding-v1", vector);
    }

    private DocumentChunk indexedDocument(Corpus corpus, String text, String spaceKey, float[] embedding) {
        FileUpload file = file(corpus, FileIngestionStatus.INDEXED);
        ParseJob parse = new ParseJob(tenant, file.getId());
        parse.markCompleted(text);
        parseJobs.save(parse);
        IngestJob indexed = new IngestJob(tenant, file.getId(), corpus.getId());
        indexed.markCompleted();
        ingestJobs.save(indexed);
        var chunk = new DocumentChunk(tenant, file.getId(), corpus.getId(), indexed.getId(),
                0, text, 0, text.length());
        if (embedding != null) {
            chunk.setEmbedding(VectorSerializer.serialize(embedding));
            chunk.setEmbeddingSpaceKey(spaceKey);
        }
        return chunks.save(chunk);
    }
}
