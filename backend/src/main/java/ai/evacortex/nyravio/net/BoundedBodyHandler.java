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
package ai.evacortex.nyravio.net;

import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;

/**
 * Provides response-size-limited body handlers for {@link java.net.http.HttpClient}.
 * Wraps the underlying stream with a byte counter that throws {@link IOException}
 * when the configured ceiling is exceeded, preventing unbounded memory consumption
 * from malicious or misconfigured endpoints.
 */
public final class BoundedBodyHandler {
    public static final class ResponseTooLargeException extends IOException {
        ResponseTooLargeException(long limit) {
            super("Response exceeds size limit of " + limit + " bytes");
        }
    }


    private BoundedBodyHandler() {}

    /**
     * Returns a {@link HttpResponse.BodyHandler} that reads the response as a UTF-8
     * string, throwing {@link IOException} if the body exceeds {@code maxBytes}.
     */
    public static HttpResponse.BodyHandler<String> ofString(long maxBytes) {
        return responseInfo -> HttpResponse.BodySubscribers.mapping(
                HttpResponse.BodySubscribers.ofInputStream(),
                is -> readBounded(is, maxBytes));
    }

    /**
     * Wraps the given stream with a byte-counting guard. Reading beyond
     * {@code maxBytes} throws {@link IOException}.
     */
    public static InputStream bounded(InputStream stream, long maxBytes) {
        return new FilterInputStream(stream) {
            private long received;

            @Override
            public int read() throws IOException {
                int result = super.read();
                if (result >= 0 && ++received > maxBytes) {
                    throw new ResponseTooLargeException(maxBytes);
                }
                return result;
            }

            @Override
            public int read(byte[] data, int offset, int length) throws IOException {
                int result = in.read(data, offset, length);
                if (result > 0 && (received += result) > maxBytes) {
                    throw new ResponseTooLargeException(maxBytes);
                }
                return result;
            }
        };
    }

    private static String readBounded(InputStream is, long maxBytes) {
        try (InputStream bounded = bounded(is, maxBytes)) {
            return new String(bounded.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }
}
