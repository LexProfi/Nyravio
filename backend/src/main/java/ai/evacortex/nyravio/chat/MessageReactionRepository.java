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

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

public interface MessageReactionRepository extends JpaRepository<MessageReaction, String> {

    List<MessageReaction> findAllByMessageIdIn(Collection<String> messageIds, Pageable pageable);

    Optional<MessageReaction> findByMessageIdAndUserIdAndEmoji(
            String messageId, String userId, String emoji);

    void deleteByMessageIdAndUserIdAndEmoji(
            String messageId, String userId, String emoji);

    long countByMessageId(String messageId);
}
