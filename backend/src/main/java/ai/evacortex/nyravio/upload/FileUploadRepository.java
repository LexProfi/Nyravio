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
package ai.evacortex.nyravio.upload;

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

public interface FileUploadRepository extends JpaRepository<FileUpload, String> {

    Optional<FileUpload> findByIdAndTenantId(String id, String tenantId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT f FROM FileUpload f WHERE f.id = :id AND f.tenantId = :tenantId")
    Optional<FileUpload> findByIdAndTenantIdForUpdate(@Param("id") String id,
                                                      @Param("tenantId") String tenantId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT f FROM FileUpload f WHERE f.tenantId = :tenantId AND f.corpusId = :corpusId ORDER BY f.id")
    List<FileUpload> lockFilesInCorpus(@Param("tenantId") String tenantId, @Param("corpusId") String corpusId);

    Optional<FileUpload> findByIdAndTenantIdAndOwnerIdAndStatus(
            String id, String tenantId, String ownerId, FileUploadStatus status);

    Page<FileUpload> findAllByTenantIdAndOwnerIdAndStatusOrderByCreatedAtDesc(
            String tenantId, String ownerId, FileUploadStatus status, Pageable pageable);

    List<FileUpload> findAllByIdInAndTenantIdAndStatus(
            Collection<String> ids, String tenantId, FileUploadStatus status);

    List<FileUpload> findAllByIdInAndTenantIdAndOwnerIdAndStatus(
            Collection<String> ids, String tenantId, String ownerId,
            FileUploadStatus status);

    Page<FileUpload> findAllByCorpusIdAndTenantIdAndStatusOrderByCreatedAtDesc(
            String corpusId, String tenantId, FileUploadStatus status, Pageable pageable);

    @Query("SELECT f.corpusId, COUNT(f) FROM FileUpload f "
            + "WHERE f.corpusId IN :corpusIds AND f.tenantId = :tenantId "
            + "GROUP BY f.corpusId")
    List<Object[]> countFilesByCorpusIds(
            @Param("corpusIds") Collection<String> corpusIds,
            @Param("tenantId") String tenantId);

    boolean existsByCorpusIdAndTenantIdAndStatusAndIngestionStatusIn(
            String corpusId, String tenantId, FileUploadStatus status,
            Collection<FileIngestionStatus> states);

    long countByCorpusIdAndTenantId(String corpusId, String tenantId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT COUNT(f) FROM FileUpload f "
            + "WHERE f.corpusId = :corpusId AND f.tenantId = :tenantId")
    long countByCorpusIdAndTenantIdForUpdate(
            @Param("corpusId") String corpusId,
            @Param("tenantId") String tenantId);

    @Query("SELECT f.corpusId, COALESCE(SUM(f.fileSize), 0) FROM FileUpload f "
            + "WHERE f.corpusId IN :corpusIds AND f.tenantId = :tenantId "
            + "GROUP BY f.corpusId")
    List<Object[]> sumFileSizesByCorpusIds(
            @Param("corpusIds") Collection<String> corpusIds,
            @Param("tenantId") String tenantId);

    @Query("SELECT COALESCE(SUM(f.fileSize), 0) FROM FileUpload f "
            + "WHERE f.corpusId = :corpusId AND f.tenantId = :tenantId")
    long sumFileSizeByCorpusId(
            @Param("corpusId") String corpusId,
            @Param("tenantId") String tenantId);

    @Modifying
    @Query("UPDATE FileUpload f SET f.corpusId = null, "
            + "f.ingestionStatus = :status WHERE f.corpusId = :corpusId AND f.tenantId = :tenantId")
    int detachAllFromCorpus(@Param("corpusId") String corpusId,
                            @Param("status") FileIngestionStatus status,
                            @Param("tenantId") String tenantId);

    /**
     * Atomically advance ingestion status forward. Returns 1 if updated,
     * 0 if the file no longer has the expected current status (CAS guard).
     */
    @Modifying
    @Query("UPDATE FileUpload f SET f.ingestionStatus = :newStatus "
            + "WHERE f.id = :id AND f.ingestionStatus = :currentStatus")
    int advanceIngestionStatusIfCurrent(@Param("id") String id,
                                         @Param("currentStatus") FileIngestionStatus currentStatus,
                                         @Param("newStatus") FileIngestionStatus newStatus);

    /**
     * Atomically mark a file as ingestion-failed. Guards against overwriting
     * an INDEXED status that was set concurrently by a successful pipeline,
     * and against mutating logically-deleted files.
     */
    @Modifying
    @Query("UPDATE FileUpload f SET f.ingestionStatus = 'FAILED' "
            + "WHERE f.id = :id AND f.tenantId = :tenantId "
            + "AND f.status <> ai.evacortex.nyravio.upload.FileUploadStatus.DELETED "
            + "AND f.ingestionStatus NOT IN "
            + "('INDEXED', 'FAILED')")
    int markIngestionFailedIfNotDone(@Param("id") String id,
                                      @Param("tenantId") String tenantId);

    @Modifying
    @Query("UPDATE FileUpload f SET f.ingestionStatus = 'UPLOADED' "
            + "WHERE f.id = :id AND f.tenantId = :tenantId")
    int resetIngestionStatusForReingestion(@Param("id") String id,
                                            @Param("tenantId") String tenantId);
}
