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
package ai.evacortex.nyravio.toolserver;

class McpTransportException extends RuntimeException {
    // Machine-readable metadata, not remote-controlled exception strings,
    // controls legacy/modern protocol negotiation.
    private final Integer httpStatus;
    private final Integer jsonRpcCode;

    McpTransportException(String message) {
        this(message, null, null, null);
    }

    McpTransportException(String message, Throwable cause) {
        this(message, cause, null, null);
    }

    McpTransportException(String message, Integer httpStatus,
                          Integer jsonRpcCode) {
        this(message, null, httpStatus, jsonRpcCode);
    }

    private McpTransportException(String message, Throwable cause,
                                  Integer httpStatus, Integer jsonRpcCode) {
        super(message, cause);
        this.httpStatus = httpStatus;
        this.jsonRpcCode = jsonRpcCode;
    }

    Integer httpStatus() {
        return httpStatus;
    }

    Integer jsonRpcCode() {
        return jsonRpcCode;
    }
}
