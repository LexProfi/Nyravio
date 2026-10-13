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
