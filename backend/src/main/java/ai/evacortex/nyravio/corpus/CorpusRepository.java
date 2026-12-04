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

import jakarta.persistence.LockModeType;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface CorpusRepository extends JpaRepository<Corpus, String> {

    Optional<Corpus> findByIdAndTenantId(String id, String tenantId);

    Page<Corpus> findAllByTenantIdAndScopeAndEnabledTrueOrderByCreatedAtDesc(
            String tenantId, CorpusScope scope, Pageable pageable);

    Page<Corpus> findAllByTenantIdAndOwnerIdAndScopeOrderByCreatedAtDesc(
            String tenantId, String ownerId, CorpusScope scope, Pageable pageable);

    Page<Corpus> findAllByTenantIdAndOwnerIdAndScopeAndEnabledTrueOrderByCreatedAtDesc(
            String tenantId, String ownerId, CorpusScope scope, Pageable pageable);

    Page<Corpus> findAllByTenantIdAndProjectIdAndScopeOrderByCreatedAtDesc(
            String tenantId, String projectId, CorpusScope scope, Pageable pageable);

    Page<Corpus> findAllByTenantIdAndProjectIdAndScopeAndEnabledTrueOrderByCreatedAtDesc(
            String tenantId, String projectId, CorpusScope scope, Pageable pageable);

    long countByTenantIdAndOwnerIdAndScope(String tenantId, String ownerId, CorpusScope scope);

    @Query("SELECT c FROM Corpus c WHERE c.tenantId = :tenantId AND c.scope = :scope "
            + "AND c.enabled = true AND LOWER(c.name) LIKE LOWER(CONCAT('%', :search, '%')) "
            + "ORDER BY c.createdAt DESC")
    Page<Corpus> searchTenantShared(@Param("tenantId") String tenantId,
                                     @Param("scope") CorpusScope scope,
                                     @Param("search") String search, Pageable pageable);

    @Query("SELECT c FROM Corpus c WHERE c.tenantId = :tenantId AND c.ownerId = :ownerId "
            + "AND c.scope = :scope AND LOWER(c.name) LIKE LOWER(CONCAT('%', :search, '%')) "
            + "ORDER BY c.createdAt DESC")
    Page<Corpus> searchByOwner(@Param("tenantId") String tenantId,
                                @Param("ownerId") String ownerId,
                                @Param("scope") CorpusScope scope,
                                @Param("search") String search, Pageable pageable);

    @Query("SELECT c FROM Corpus c WHERE c.tenantId = :tenantId AND c.projectId = :projectId "
            + "AND c.scope = :scope AND LOWER(c.name) LIKE LOWER(CONCAT('%', :search, '%')) "
            + "ORDER BY c.createdAt DESC")
    Page<Corpus> searchByProject(@Param("tenantId") String tenantId,
                                  @Param("projectId") String projectId,
                                  @Param("scope") CorpusScope scope,
                                  @Param("search") String search, Pageable pageable);

    Page<Corpus> findAllByTenantIdAndScopeOrderByCreatedAtDesc(
            String tenantId, CorpusScope scope, Pageable pageable);

    // Unpaginated queries for complete authorization universe resolution
    List<Corpus> findAllByTenantIdAndScopeAndEnabledTrue(
            String tenantId, CorpusScope scope);

    List<Corpus> findAllByTenantIdAndOwnerIdAndScopeAndEnabledTrue(
            String tenantId, String ownerId, CorpusScope scope);

    List<Corpus> findAllByTenantIdAndProjectIdAndScopeAndEnabledTrue(
            String tenantId, String projectId, CorpusScope scope);

    /**
     * Acquire a row-level exclusive lock on the corpus for the duration of
     * the current transaction. Used by the ingestion pipeline to serialize
     * generation sequence increments for the same corpus.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT c FROM Corpus c WHERE c.id = :id")
    Optional<Corpus> findByIdForUpdate(@Param("id") String id);

    List<Corpus> findAllByIdInAndTenantId(Collection<String> ids, String tenantId);

    @Modifying
    @Query("UPDATE Corpus c SET c.scope = 'USER_PRIVATE', c.projectId = null "
            + "WHERE c.projectId = :projectId AND c.scope = 'PROJECT_PRIVATE'")
    int reclaimProjectCorpora(@Param("projectId") String projectId);

    @Query("SELECT c FROM Corpus c WHERE c.tenantId = :tenantId AND c.scope = :scope "
            + "AND LOWER(c.name) LIKE LOWER(CONCAT('%', :search, '%')) "
            + "ORDER BY c.createdAt DESC")
    Page<Corpus> searchTenantSharedAll(@Param("tenantId") String tenantId,
                                       @Param("scope") CorpusScope scope,
                                       @Param("search") String search, Pageable pageable);
}
