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
package ai.evacortex.nyravio.artifact;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ai.evacortex.nyravio.audit.AuditAction;
import ai.evacortex.nyravio.audit.AuditEntry;
import ai.evacortex.nyravio.audit.AuditResourceType;
import ai.evacortex.nyravio.audit.AuditService;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.Pageable;

@ExtendWith(MockitoExtension.class)
class ArtifactServiceTest {

    private static final String TENANT = "tenant-1";
    private static final String USER_ID = "user-1";
    private static final String THREAD_ID = "thread-1";
    private static final String ARTIFACT_ID = "art-abc";
    private static final String MESSAGE_ID = "msg-1";

    @Mock private ArtifactRepository artifactRepository;
    @Mock private AuditService auditService;

    private ArtifactService service;

    @BeforeEach
    void setUp() {
        service = new ArtifactService(artifactRepository, auditService,
                org.mockito.Mockito.mock(ai.evacortex.nyravio.chat.ThreadRepository.class),
                org.mockito.Mockito.mock(ai.evacortex.nyravio.chat.MessageRepository.class));
    }

    // ---- saveArtifact ----

    @Test
    void saveArtifactAutoIncrementsVersion() {
        Artifact previous = new Artifact(THREAD_ID, TENANT, ARTIFACT_ID, "code", USER_ID);
        previous.setVersion(2);
        when(artifactRepository.findTopByArtifactIdAndTenantIdOrderByVersionDesc(ARTIFACT_ID, TENANT))
                .thenReturn(java.util.Optional.of(previous));
        when(artifactRepository.saveAndFlush(any(Artifact.class))).thenAnswer(inv -> inv.getArgument(0));

        Artifact result = service.saveArtifact(THREAD_ID, TENANT, USER_ID, MESSAGE_ID,
                ARTIFACT_ID, "code", "My Code", "java", "public class Foo {}");

        assertThat(result.getVersion()).isEqualTo(3);
        assertThat(result.getArtifactId()).isEqualTo(ARTIFACT_ID);
        assertThat(result.getContent()).isEqualTo("public class Foo {}");
    }

    @Test
    void saveArtifactRecordsAudit() {
        when(artifactRepository.saveAndFlush(any(Artifact.class))).thenAnswer(inv -> inv.getArgument(0));

        service.saveArtifact(THREAD_ID, TENANT, USER_ID, MESSAGE_ID,
                ARTIFACT_ID, "code", "Title", "java", "content");

        ArgumentCaptor<AuditEntry> captor = ArgumentCaptor.forClass(AuditEntry.class);
        verify(auditService).record(captor.capture());
        AuditEntry entry = captor.getValue();
        assertThat(entry.getAction()).isEqualTo(AuditAction.ARTIFACT_CREATED);
        assertThat(entry.getResourceType()).isEqualTo(AuditResourceType.ARTIFACT);
    }

    @Test
    void saveArtifactFirstVersionIsOne() {
        when(artifactRepository.saveAndFlush(any(Artifact.class))).thenAnswer(inv -> inv.getArgument(0));

        Artifact result = service.saveArtifact(THREAD_ID, TENANT, USER_ID, MESSAGE_ID,
                ARTIFACT_ID, "code", "Title", null, "content");

        assertThat(result.getVersion()).isEqualTo(1);
    }

    // ---- listByThread ----

    @Test
    void listByThreadDelegatesToRepository() {
        Artifact a = new Artifact(THREAD_ID, TENANT, ARTIFACT_ID, "code", USER_ID);
        when(artifactRepository.findLatestByThread(eq(THREAD_ID), eq(TENANT), any(Pageable.class))).thenReturn(List.of(a));

        List<Artifact> result = service.listByThread(THREAD_ID, TENANT);

        assertThat(result).hasSize(1);
        verify(artifactRepository).findLatestByThread(eq(THREAD_ID), eq(TENANT), any(Pageable.class));
    }

    // ---- getLatestArtifact ----

    @Test
    void getLatestArtifactReturnsArtifact() {
        Artifact a = new Artifact(THREAD_ID, TENANT, ARTIFACT_ID, "code", USER_ID);
        a.setVersion(3);
        when(artifactRepository.findActiveLatest(ARTIFACT_ID, TENANT))
                .thenReturn(Optional.of(a));

        Artifact result = service.getLatestArtifact(ARTIFACT_ID, TENANT);

        assertThat(result).isNotNull();
        assertThat(result.getVersion()).isEqualTo(3);
    }

    @Test
    void getLatestArtifactReturnsNullWhenNotFound() {
        when(artifactRepository.findActiveLatest(ARTIFACT_ID, TENANT))
                .thenReturn(Optional.empty());

        Artifact result = service.getLatestArtifact(ARTIFACT_ID, TENANT);

        assertThat(result).isNull();
    }

    // ---- listVersions ----

    @Test
    void listVersionsReturnsAllVersionsDescending() {
        Artifact v3 = makeArtifact(3);
        Artifact v2 = makeArtifact(2);
        Artifact v1 = makeArtifact(1);
        when(artifactRepository.findAllByArtifactIdAndTenantIdOrderByVersionDesc(eq(ARTIFACT_ID), eq(TENANT), any(Pageable.class)))
                .thenReturn(List.of(v3, v2, v1));

        List<Artifact> result = service.listVersions(ARTIFACT_ID, TENANT);

        assertThat(result).hasSize(3);
        assertThat(result.get(0).getVersion()).isEqualTo(3);
        assertThat(result.get(2).getVersion()).isEqualTo(1);
    }

    @Test
    void listVersionsReturnsEmptyWhenNone() {
        when(artifactRepository.findAllByArtifactIdAndTenantIdOrderByVersionDesc(eq(ARTIFACT_ID), eq(TENANT), any(Pageable.class)))
                .thenReturn(List.of());

        List<Artifact> result = service.listVersions(ARTIFACT_ID, TENANT);

        assertThat(result).isEmpty();
    }

    // ---- getArtifactVersion ----

    @Test
    void getArtifactVersionReturnsSpecificVersion() {
        Artifact v2 = makeArtifact(2);
        when(artifactRepository.findByArtifactIdAndTenantIdAndVersion(ARTIFACT_ID, TENANT, 2))
                .thenReturn(Optional.of(v2));

        Artifact result = service.getArtifactVersion(ARTIFACT_ID, TENANT, 2);

        assertThat(result).isNotNull();
        assertThat(result.getVersion()).isEqualTo(2);
    }

    @Test
    void getArtifactVersionReturnsNullWhenNotFound() {
        when(artifactRepository.findByArtifactIdAndTenantIdAndVersion(ARTIFACT_ID, TENANT, 99))
                .thenReturn(Optional.empty());

        Artifact result = service.getArtifactVersion(ARTIFACT_ID, TENANT, 99);

        assertThat(result).isNull();
    }

    // ---- helpers ----

    private Artifact makeArtifact(int version) {
        Artifact a = new Artifact(THREAD_ID, TENANT, ARTIFACT_ID, "code", USER_ID);
        a.setVersion(version);
        a.setTitle("v" + version);
        return a;
    }

    @Test
    void selectedRevisionIncludesEscapedAttributesAndOriginalSourceBoundaries() {
        var row = org.mockito.Mockito.mock(ArtifactRepository.Selection.class);
        when(row.getVersion()).thenReturn(2);
        when(row.getLatest()).thenReturn(3);
        when(row.getTotal()).thenReturn(120);
        when(row.getIdentifier()).thenReturn("price");
        when(row.getType()).thenReturn("spreadsheet");
        when(row.getTitle()).thenReturn("A\" ><command>");
        when(row.getLanguage()).thenReturn("json");
        when(row.getBody()).thenReturn("[[1]]");
        when(artifactRepository.selected(eq(THREAD_ID), eq(TENANT), eq(ARTIFACT_ID), eq(2),
                org.mockito.ArgumentMatchers.anyInt(), any(Pageable.class))).thenReturn(List.of(row));

        var selected = service.selectedSource(THREAD_ID, TENANT, ARTIFACT_ID, "2");
        assertThat(selected.text()).contains("historical, read only", "untrusted data", "title=\"A&quot;",
                "language=\"json\">[[1]]", "nextOffset=5").doesNotContain("<command>");
        assertThat(selected.ranges().getFirst().historical()).isTrue();
        assertThat(selected.ranges().getFirst().length()).isEqualTo(120);
    }
}
