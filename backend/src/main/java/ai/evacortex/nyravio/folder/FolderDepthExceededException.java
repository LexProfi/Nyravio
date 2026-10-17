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
package ai.evacortex.nyravio.folder;

import ai.evacortex.nyravio.error.NyravioException;
import org.springframework.http.HttpStatus;

public class FolderDepthExceededException extends NyravioException {

    public FolderDepthExceededException(int limit, int attempted) {
        super("Folder depth limit exceeded: maximum " + limit
                + " levels allowed, operation would result in " + attempted);
    }

    @Override
    public HttpStatus httpStatus() {
        return HttpStatus.CONFLICT;
    }
}
