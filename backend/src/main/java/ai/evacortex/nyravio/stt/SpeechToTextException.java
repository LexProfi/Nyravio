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
package ai.evacortex.nyravio.stt;

import ai.evacortex.nyravio.error.NyravioException;
import org.springframework.http.HttpStatus;

public class SpeechToTextException extends NyravioException {

    public enum ErrorCode {
        DISABLED(HttpStatus.SERVICE_UNAVAILABLE),
        PROVIDER_UNAVAILABLE(HttpStatus.SERVICE_UNAVAILABLE),
        TRANSCRIPTION_FAILED(HttpStatus.BAD_GATEWAY),
        AUDIO_TOO_LONG(HttpStatus.BAD_REQUEST),
        AUDIO_TOO_LARGE(HttpStatus.BAD_REQUEST),
        UNSUPPORTED_FORMAT(HttpStatus.BAD_REQUEST),
        PROVIDER_RATE_LIMITED(HttpStatus.TOO_MANY_REQUESTS);

        private final HttpStatus status;

        ErrorCode(HttpStatus status) {
            this.status = status;
        }

        public HttpStatus status() {
            return status;
        }
    }

    private final ErrorCode errorCode;

    public SpeechToTextException(ErrorCode errorCode, String message) {
        super(message);
        this.errorCode = errorCode;
    }

    public SpeechToTextException(ErrorCode errorCode, String message,
                                  Throwable cause) {
        super(message, cause);
        this.errorCode = errorCode;
    }

    public ErrorCode errorCode() {
        return errorCode;
    }

    @Override
    public HttpStatus httpStatus() {
        return errorCode.status();
    }
}
