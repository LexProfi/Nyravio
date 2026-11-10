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
package ai.evacortex.nyravio.chat;

import java.util.List;
import java.util.Optional;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

public interface MessageRepository extends JpaRepository<ChatMessage, String> {

    Page<ChatMessage> findAllByThreadIdOrderByCreatedAtAsc(String threadId, Pageable pageable);

    Page<ChatMessage> findAllByThreadIdOrderByCreatedAtDesc(String threadId, Pageable pageable);

    /** Query the live branch before applying pagination. */
    Page<ChatMessage> findAllByThreadIdAndTruncatedFalseOrderByCreatedAtDescIdDesc(
            String threadId, Pageable pageable);

    Page<ChatMessage> findAllByThreadIdAndTruncatedFalseOrderByCreatedAtAscIdAsc(
            String threadId, Pageable pageable);

    List<ChatMessage> findAllByThreadIdAndTruncatedFalseOrderByCreatedAtAscIdAsc(
            String threadId);

    long countByThreadIdAndTenantId(String threadId, String tenantId);

    void deleteAllByThreadId(String threadId);

    Optional<ChatMessage> findByIdAndThreadId(String id, String threadId);

    List<ChatMessage> findAllByThreadIdAndParentMessageIdOrderByCreatedAtAsc(
            String threadId, String parentMessageId);

    @Modifying
    @Query("UPDATE ChatMessage m SET m.activeGeneration = false "
            + "WHERE m.threadId = :threadId AND m.tenantId = :tenantId")
    int clearActiveGenerations(String threadId, String tenantId);
}
