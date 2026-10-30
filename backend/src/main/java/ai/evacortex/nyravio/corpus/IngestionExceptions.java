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

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.concurrent.TimeoutException;

/**
 * Shared exception classification for the ingestion pipeline and
 * vector search subsystem.
 */
final class IngestionExceptions {

    private IngestionExceptions() {}

    /**
     * Returns {@code true} if the throwable (or any of its causes)
     * indicates a transient failure that may succeed on retry:
     * I/O errors, unchecked I/O wrappers, and timeouts.
     */
    static boolean isTransient(Throwable t) {
        Throwable cause = t;
        while (cause != null) {
            if (cause instanceof IOException
                    || cause instanceof UncheckedIOException
                    || cause instanceof TimeoutException) {
                return true;
            }
            cause = cause.getCause();
        }
        return false;
    }

    /**
     * Returns {@code true} if the throwable (or any of its causes)
     * is a {@link TimeoutException}.
     */
    static boolean hasTimeoutCause(Throwable t) {
        Throwable cause = t;
        while (cause != null) {
            if (cause instanceof TimeoutException) {
                return true;
            }
            cause = cause.getCause();
        }
        return false;
    }
}
