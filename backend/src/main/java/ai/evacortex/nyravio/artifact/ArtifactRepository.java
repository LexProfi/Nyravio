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

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface ArtifactRepository extends JpaRepository<Artifact, String> {

    interface Identity {
        String getModelIdentifier();
        String getArtifactId();
    }

    List<Identity> findByThreadIdAndTenantIdAndVersion(String threadId, String tenantId, int version);

    Optional<Artifact> findTopByArtifactIdAndTenantIdOrderByVersionDesc(String artifactId, String tenantId);

    // Legacy imports may have no message anchor. An alternative response must
    // never displace the visible revision, even when its version is higher.
    String ACTIVE = " not exists (select m.id from ChatMessage m where m.id = a.messageId "
            + "and m.threadId = a.threadId and m.tenantId = a.tenantId and m.truncated = true) ";
    String LATEST = " and not exists (select b.id from Artifact b where b.artifactId = a.artifactId "
            + "and b.tenantId = a.tenantId and b.threadId = a.threadId and b.version > a.version and "
            + "not exists (select n.id from ChatMessage n where n.id = b.messageId and n.threadId = b.threadId "
            + "and n.tenantId = b.tenantId and n.truncated = true)) ";

    @Query("select a from Artifact a where a.threadId = ?1 and a.tenantId = ?2 and " + ACTIVE
            + LATEST + " order by a.createdAt asc")
    List<Artifact> findLatestByThread(String threadId, String tenantId, Pageable pageable);

    @Query("select a from Artifact a where a.artifactId = ?1 and a.tenantId = ?2 and " + ACTIVE
            + LATEST)
    Optional<Artifact> findActiveLatest(String artifactId, String tenantId);

    @Query("select a from Artifact a where a.artifactId = ?1 and a.tenantId = ?2 and " + ACTIVE
            + " order by a.version desc")
    List<Artifact> findAllByArtifactIdAndTenantIdOrderByVersionDesc(
            String artifactId, String tenantId, Pageable pageable);

    @Query("select a from Artifact a where a.artifactId = ?1 and a.tenantId = ?2 and a.version = ?3 and " + ACTIVE)
    Optional<Artifact> findByArtifactIdAndTenantIdAndVersion(String artifactId, String tenantId, int version);

    void deleteAllByThreadIdAndTenantId(String threadId, String tenantId);

    @Modifying
    @Query("DELETE FROM Artifact a WHERE a.threadId IN :threadIds AND a.tenantId = :tenantId")
    int deleteAllByThreadIdInAndTenantId(@Param("threadIds") Collection<String> threadIds,
                                         @Param("tenantId") String tenantId);

    // Only anchors on the selected branch are eligible, including edits that keep
    // the original message ID. Never resolve the latest version across branches.
    @Query("select distinct a.messageId from Artifact a where a.threadId = :threadId "
            + "and a.tenantId = :tenantId and a.messageId in :ids")
    List<String> anchors(@Param("threadId") String threadId, @Param("tenantId") String tenantId,
                         @Param("ids") Collection<String> ids);

    interface Selection extends Excerpt {
        String getMetadata();
        String getTitle();
        String getLanguage();
        int getLatest();
    }

    @Query("""
            select a.modelIdentifier as identifier, a.type as type, a.version as version,
                m.metadata as metadata, a.title as title, a.language as language, length(a.content) as total,
                (select max(b.version) from Artifact b join ChatMessage n on n.id=b.messageId
                    and n.tenantId=b.tenantId and n.threadId=b.threadId
                    where b.artifactId=a.artifactId and b.threadId=a.threadId and b.tenantId=a.tenantId
                    and n.truncated=false) as latest,
                case when lower(a.type) = 'image' then null else substring(a.content, 1, :limitChars) end as body
            from Artifact a join ChatMessage m on m.id = a.messageId and m.threadId = a.threadId
                and m.tenantId = a.tenantId
            where a.threadId = :thread and a.tenantId = :tenant and a.artifactId = :handle
              and (:revision is null or a.version = :revision)
              and m.truncated = false and m.role = ai.evacortex.nyravio.chat.MessageRole.ASSISTANT
            order by a.version desc
            """)
    List<Selection> selected(@Param("thread") String thread, @Param("tenant") String tenant,
                             @Param("handle") String handle, @Param("revision") Integer revision,
                             @Param("limitChars") int limit, Pageable page);

    interface Excerpt {
        String getIdentifier();
        String getType();
        String getBody();
        int getVersion();
        int getTotal();
    }

    @Query("""
            select a.modelIdentifier as identifier, a.type as type, a.version as version, length(a.content) as total,
                case when lower(a.type) = 'image' then null else substring(a.content, 1, 8192) end as body
            from Artifact a where a.threadId = :threadId and a.tenantId = :tenantId and a.messageId = :anchor
              and not (a.version=1 and a.modelIdentifier=concat('inline-',a.artifactId))
              and a.version = (select max(b.version) from Artifact b where b.tenantId = a.tenantId
                  and b.threadId = a.threadId and b.messageId = a.messageId and b.artifactId = a.artifactId)
            order by a.createdAt desc, a.id
            """)
    List<Excerpt> excerpts(@Param("threadId") String threadId, @Param("tenantId") String tenantId,
                           @Param("anchor") String anchor, Pageable page);

    // Project metadata only. Edits keep their original anchor, so only the
    // newest version at each message should produce a card.
    @Query("""
            select a.artifactId, a.messageId, a.version, a.type, a.title, a.language
            from Artifact a where a.threadId = :threadId and a.tenantId = :tenantId
              and a.artifactId in :handles and a.messageId is not null
              and not exists (select m.id from ChatMessage m where m.id=a.messageId
                  and m.threadId=a.threadId and m.tenantId=a.tenantId and m.truncated=true)
              and a.version = (select max(b.version) from Artifact b where b.tenantId = a.tenantId
                  and b.threadId = a.threadId and b.messageId = a.messageId and b.artifactId = a.artifactId)
            """)
    List<ArtifactSummaryResponse.Reference> messageVersions(
            @Param("threadId") String threadId, @Param("tenantId") String tenantId,
            @Param("handles") Collection<String> handles);
}
