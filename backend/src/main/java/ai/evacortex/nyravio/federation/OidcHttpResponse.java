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
package ai.evacortex.nyravio.federation;

import ai.evacortex.nyravio.net.BoundedBodyHandler;
import java.nio.charset.StandardCharsets;
import org.springframework.web.client.RestClient;

final class OidcHttpResponse {
    private static final int MAX_BYTES = 524_288;

    private OidcHttpResponse() {}

    static String read(RestClient.RequestHeadersSpec<?> request) {
        // Read within the exchange, before RestClient closes the response stream.
        return request.exchange((sent, response) -> {
            if (!response.getStatusCode().is2xxSuccessful()) {
                throw new SsoAuthenticationException("OIDC endpoint returned an unsuccessful status");
            }
            var body = BoundedBodyHandler.bounded(response.getBody(), MAX_BYTES);
            return new String(body.readAllBytes(), StandardCharsets.UTF_8);
        });
    }
}
