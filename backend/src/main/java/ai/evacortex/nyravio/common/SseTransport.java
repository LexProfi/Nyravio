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
package ai.evacortex.nyravio.common;

import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.context.request.async.AsyncRequestNotUsableException;
import org.springframework.web.util.DisconnectedClientHelper;

/** MVC cancels the reactive subscription when the emitter fails. The subsequent
 * async error dispatch must not try to serialize JSON to the closed SSE output. */
public interface SseTransport {

    @ExceptionHandler(AsyncRequestNotUsableException.class)
    default void closedStream(AsyncRequestNotUsableException failure,
                              HttpServletResponse response) throws AsyncRequestNotUsableException {
        String type = response.getContentType();
        if (type == null || !MediaType.TEXT_EVENT_STREAM.isCompatibleWith(MediaType.parseMediaType(type))) {
            throw failure;
        }
        var log = LoggerFactory.getLogger(getClass());
        Throwable cause = failure.getCause();
        if (cause != null && DisconnectedClientHelper.isClientDisconnectedException(cause)) {
            log.debug("SSE client disconnected");
        } else {
            log.warn("SSE response became unusable", failure);
        }
    }
}
