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
package ai.evacortex.nyravio.imagegen;

import ai.evacortex.nyravio.error.NyravioException;
import org.springframework.http.HttpStatus;

public class ImageGenerationException extends NyravioException {

    public ImageGenerationException(String message) {
        super(message);
    }

    public ImageGenerationException(String message, Throwable cause) {
        super(message, cause);
    }

    static final class Refused extends ImageGenerationException {
        Refused(String message) { super(message); }
    }

    boolean rejected() { return this instanceof Refused; }

    @Override
    public HttpStatus httpStatus() {
        return HttpStatus.UNPROCESSABLE_CONTENT;
    }
}
