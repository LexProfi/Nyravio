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
package ai.evacortex.nyravio.toolserver;

import ai.evacortex.nyravio.identity.TokenClaims;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.authentication.InsufficientAuthenticationException;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/user/tool-servers")
public class PersonalToolServerController {

    private final PersonalToolServerService service;

    public PersonalToolServerController(
            PersonalToolServerService service) {
        this.service = service;
    }

    @GetMapping
    public ResponseEntity<List<PersonalToolServerResponse>> list(
            HttpServletRequest request) {
        TokenClaims claims = requireClaims(request);
        List<PersonalToolServerResponse> responses =
                service.listServers(
                        claims.tenantId(), claims.subject())
                        .stream()
                        .map(PersonalToolServerResponse::from)
                        .toList();
        return ResponseEntity.ok(responses);
    }

    @GetMapping("/{id}")
    public ResponseEntity<PersonalToolServerResponse> get(
            @PathVariable String id,
            HttpServletRequest request) {
        TokenClaims claims = requireClaims(request);
        PersonalToolServer server = service.getServer(
                claims.tenantId(), claims.subject(), id);
        return ResponseEntity.ok(
                PersonalToolServerResponse.from(server));
    }

    @PostMapping
    public ResponseEntity<PersonalToolServerResponse> create(
            @Valid @RequestBody PersonalToolServerRequest body,
            HttpServletRequest request) {
        TokenClaims claims = requireClaims(request);
        PersonalToolServer created = service.createServer(
                claims.tenantId(), claims.subject(), body);
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(PersonalToolServerResponse.from(created));
    }

    @PutMapping("/{id}")
    public ResponseEntity<PersonalToolServerResponse> update(
            @PathVariable String id,
            @Valid @RequestBody PersonalToolServerRequest body,
            HttpServletRequest request) {
        TokenClaims claims = requireClaims(request);
        PersonalToolServer updated = service.updateServer(
                claims.tenantId(), claims.subject(), id, body);
        return ResponseEntity.ok(
                PersonalToolServerResponse.from(updated));
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Void> delete(
            @PathVariable String id,
            HttpServletRequest request) {
        TokenClaims claims = requireClaims(request);
        service.deleteServer(
                claims.tenantId(), claims.subject(), id);
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/{id}/verify")
    public ResponseEntity<ConnectionVerifyResponse> verify(
            @PathVariable String id,
            HttpServletRequest request) {
        TokenClaims claims = requireClaims(request);
        ConnectionVerifyResponse result =
                service.verifyConnection(
                        claims.tenantId(), claims.subject(), id);
        return ResponseEntity.ok(result);
    }

    @PostMapping("/{id}/discover")
    public ResponseEntity<ToolDiscoveryResponse> discover(
            @PathVariable String id,
            HttpServletRequest request) {
        TokenClaims claims = requireClaims(request);
        ToolDiscoveryResponse result = service.discoverTools(
                claims.tenantId(), claims.subject(), id);
        return ResponseEntity.ok(result);
    }

    private static TokenClaims requireClaims(
            HttpServletRequest request) {
        TokenClaims claims = (TokenClaims) request.getAttribute(
                "tokenClaims");
        if (claims == null) {
            throw new InsufficientAuthenticationException(
                    "Authentication required");
        }
        return claims;
    }
}
