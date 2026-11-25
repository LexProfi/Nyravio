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
package ai.evacortex.nyravio.identity;

import ai.evacortex.nyravio.error.NyravioException;
import org.springframework.http.HttpStatus;

/**
 * Thrown when a token refresh must be rejected AFTER session rotation has
 * already occurred within the same transaction. Using an exception instead
 * of returning a plain 401 ResponseEntity ensures Spring rolls back the
 * transaction, preventing orphaned rotated credentials.
 */
public class RefreshRejectedException extends NyravioException {

    public RefreshRejectedException(String reason) {
        super("Refresh rejected: " + reason);
    }

    @Override
    public HttpStatus httpStatus() {
        return HttpStatus.UNAUTHORIZED;
    }
}
