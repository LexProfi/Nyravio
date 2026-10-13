/*
 * Copyright 2026 Aleksandr Listopad
 * SPDX-License-Identifier: Apache-2.0
 */
package ai.evacortex.nyravio.error;

import org.springframework.http.HttpStatus;

/**
 * Base exception for all application-level errors.
 * Subclasses define their HTTP status mapping.
 */
public abstract class NyravioException extends RuntimeException {

    protected NyravioException(String message) {
        super(message);
    }

    protected NyravioException(String message, Throwable cause) {
        super(message, cause);
    }

    public abstract HttpStatus httpStatus();
}
