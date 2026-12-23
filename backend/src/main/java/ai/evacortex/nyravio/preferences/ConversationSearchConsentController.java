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
package ai.evacortex.nyravio.preferences;

import ai.evacortex.nyravio.identity.TokenClaims;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.JsonNode;

@RestController
@RequestMapping("/api/preferences/conversation-search")
public class ConversationSearchConsentController {
    private final ConversationSearchConsent consent;

    public ConversationSearchConsentController(ConversationSearchConsent consent) {
        this.consent = consent;
    }

    public record Permission(boolean enabled) {}

    @GetMapping
    public Permission get(@RequestAttribute("tokenClaims") TokenClaims claims) {
        return new Permission(consent.allowed(claims.tenantId(), claims.subject()));
    }

    @PutMapping
    public Permission update(@RequestAttribute("tokenClaims") TokenClaims claims, @RequestBody JsonNode body) {
        if (!body.path("enabled").isBoolean()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Expected a boolean enabled flag");
        }
        return new Permission(consent.update(claims.tenantId(), claims.subject(), body.get("enabled").booleanValue()));
    }
}
