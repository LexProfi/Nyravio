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
package ai.evacortex.nyravio.llm;

import java.util.concurrent.CompletableFuture;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * Foundation tool dispatcher. Routes tool calls by name prefix but
 * has no registered handlers — all calls return
 * {@link ToolCallResult.Failure}. Future iterations add built-in
 * handlers (memory, code, knowledge) and external tool server
 * clients.
 */
@Service
public class DefaultToolDispatcher implements ToolDispatcher {

    private static final Logger log =
            LoggerFactory.getLogger(DefaultToolDispatcher.class);

    @Override
    public CompletableFuture<ToolCallResult> dispatch(
            AccumulatedToolCall call,
            ToolDispatchContext context) {

        ToolNameRouter.ParsedName parsed =
                ToolNameRouter.parse(call.name());

        if (parsed.isExternal()) {
            log.info("External tool '{}' on server '{}' "
                            + "— no handler (correlationId={})",
                    parsed.localName(), parsed.serverPrefix(),
                    context.correlationId());
            return CompletableFuture.completedFuture(
                    new ToolCallResult.Failure(
                            call.toolCallId(), call.name(),
                            "Tool server '" + parsed.serverPrefix()
                                    + "' is not available"));
        }

        log.info("Built-in tool '{}' — no handler "
                        + "(correlationId={})",
                call.name(), context.correlationId());
        return CompletableFuture.completedFuture(
                new ToolCallResult.Failure(
                        call.toolCallId(), call.name(),
                        "Tool '" + call.name()
                                + "' is not available"));
    }
}
