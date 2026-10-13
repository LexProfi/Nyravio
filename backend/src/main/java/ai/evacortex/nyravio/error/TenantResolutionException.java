/*
 * Copyright 2026 Aleksandr Listopad
 * SPDX-License-Identifier: Apache-2.0
 */
package ai.evacortex.nyravio.error;

import org.springframework.http.HttpStatus;

public class TenantResolutionException extends NyravioException {

    public TenantResolutionException(String message) {
        super(message);
    }

    @Override
    public HttpStatus httpStatus() {
        return HttpStatus.BAD_REQUEST;
    }
}
