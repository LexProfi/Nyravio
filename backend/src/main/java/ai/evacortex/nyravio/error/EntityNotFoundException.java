/*
 * Copyright 2026 Aleksandr Listopad
 * SPDX-License-Identifier: Apache-2.0
 */
package ai.evacortex.nyravio.error;

import org.springframework.http.HttpStatus;

public class EntityNotFoundException extends NyravioException {

    private final String entityType;

    public EntityNotFoundException(String entityType, Object id) {
        super(entityType + " not found: " + id);
        this.entityType = entityType;
    }

    public String entityType() {
        return entityType;
    }

    @Override
    public HttpStatus httpStatus() {
        return HttpStatus.NOT_FOUND;
    }
}
