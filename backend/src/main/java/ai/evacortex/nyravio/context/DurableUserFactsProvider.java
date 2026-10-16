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
package ai.evacortex.nyravio.context;

import ai.evacortex.nyravio.llm.LlmRole;
import ai.evacortex.nyravio.llm.MessageEntry;
import ai.evacortex.nyravio.memory.PersonalMemoryService;
import ai.evacortex.nyravio.memory.UserFact;
import java.util.List;
import org.springframework.stereotype.Service;

@Service
public class DurableUserFactsProvider implements ContentProvider {

    static final String OPENING_LINE =
            "Known facts about the current user:";

    private final PersonalMemoryService memoryService;

    public DurableUserFactsProvider(PersonalMemoryService memoryService) {
        this.memoryService = memoryService;
    }

    @Override
    public ContentClass targetClass() {
        return ContentClass.DURABLE_USER_FACTS;
    }

    @Override
    public ContentBlock provide(AssemblyContext context, int budgetTokens) {
        if (context.userId() == null) {
            return emptyBlock("no user context");
        }

        List<UserFact> facts = memoryService.retrieveForContext(
                context.tenantId(), context.userId(), context.projectId(),
                null, PersonalMemoryService.DEFAULT_TOP_K);

        if (facts.isEmpty()) {
            return emptyBlock("no facts stored");
        }

        String body = format(facts);
        int tokenCount = TokenEstimator.estimate(body);

        if (tokenCount > budgetTokens && facts.size() > 1) {
            int reducedCount = Math.max(1, facts.size() * budgetTokens / tokenCount);
            facts = facts.subList(0, reducedCount);
            body = format(facts);
            tokenCount = TokenEstimator.estimate(body);
        }

        MessageEntry message = new MessageEntry(
                LlmRole.SYSTEM, body, null, null);

        return new ContentBlock(
                ContentClass.DURABLE_USER_FACTS,
                List.of(message), tokenCount, facts.size(), 1.0, null, true);
    }

    private String format(List<UserFact> facts) {
        StringBuilder sb = new StringBuilder(OPENING_LINE);
        for (UserFact fact : facts) {
            sb.append('\n').append("- ").append(fact.getContent());
        }
        return sb.toString();
    }

    private ContentBlock emptyBlock(String reason) {
        return new ContentBlock(
                ContentClass.DURABLE_USER_FACTS,
                List.of(), 0, 0, 0.0, reason, false);
    }
}
