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
package ai.evacortex.nyravio.chat;

import ai.evacortex.nyravio.identity.TokenClaims;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;
import tools.jackson.databind.JsonNode;

@RestController
@RequestMapping("/api")
public class SharingController {
    private final SharingService service;
    SharingController(SharingService service) { this.service = service; }

    private static TokenClaims claims(HttpServletRequest request) {
        if (request.getAttribute("tokenClaims") instanceof TokenClaims c) return c;
        throw new org.springframework.security.authentication.InsufficientAuthenticationException("Authentication required");
    }

    @GetMapping("/threads/{id}/share")
    public ResponseEntity<SharingService.State> state(@PathVariable String id, HttpServletRequest request) {
        var c = claims(request);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(service.state(c.tenantId(), c.subject(), id));
    }

    @PostMapping("/threads/{id}/share/review")
    public ResponseEntity<PublicationSnapshots.Review> review(@PathVariable String id, @RequestParam(required = false) String publicationId,
            @RequestParam long revision, @RequestParam(defaultValue = "false") boolean includeCanvas,
            HttpServletRequest request) {
        var c = claims(request);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(service.review(c.tenantId(),
                c.subject(), id, publicationId, revision, includeCanvas, hours(request, false)));
    }

    @PostMapping("/threads/{id}/share")
    public ResponseEntity<SharingService.State> change(@PathVariable String id,
            @RequestParam(defaultValue = "CREATE") SharingService.Action action,
            @RequestParam(required = false) String publicationId,
            @RequestParam(defaultValue = "false") boolean includeCanvas,
            @RequestParam(required = false) Long revision, HttpServletRequest request) {
        var c = claims(request);
        if (request.getParameter("includeCanvas") != null && action != SharingService.Action.CREATE
                && action != SharingService.Action.UPDATE) throw new IllegalArgumentException("Unexpected parameters");
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(service.change(c.tenantId(), c.subject(),
                id, action, hours(request, true), publicationId, revision, includeCanvas,
                request.getHeader("X-Snapshot-Review")));
    }

    private static Integer hours(HttpServletRequest request, boolean allowAction) {
        if (request.getParameterMap().entrySet().stream().anyMatch(e -> e.getValue().length != 1
                || !allowAction && e.getKey().equals("action")
                || !java.util.Set.of("action", "revision", "expiresInHours", "publicationId", "includeCanvas").contains(e.getKey()))) throw new IllegalArgumentException("Unexpected parameters");
        String[] raw = request.getParameterValues("expiresInHours");
        if (raw != null && (raw.length != 1 || !raw[0].matches("[1-9][0-9]{0,3}")))
            throw new IllegalArgumentException("Invalid expiry in hours");
        return raw == null ? null : Integer.valueOf(raw[0]);
    }

    @DeleteMapping("/threads/{id}/share")
    public ResponseEntity<Void> revoke(@PathVariable String id, HttpServletRequest request) {
        var c = claims(request);
        service.revoke(c.tenantId(), c.subject(), id);
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/admin/sharing")
    @PreAuthorize("hasRole('ADMIN') or hasRole('SYSTEM_ADMIN')")
    public SharingService.Policy policy(HttpServletRequest request) {
        return service.policy(claims(request).tenantId());
    }

    @PutMapping("/admin/sharing")
    @PreAuthorize("hasRole('ADMIN') or hasRole('SYSTEM_ADMIN')")
    public SharingService.Policy configure(@RequestBody JsonNode body, HttpServletRequest request) {
        var c = claims(request);
        if (!body.path("shareEnabled").isBoolean() || !body.path("defaultHours").isInt()
                || !body.path("revision").isIntegralNumber() || !body.path("revision").canConvertToLong())
            throw new IllegalArgumentException("Invalid sharing settings");
        return service.configure(c.tenantId(), c.subject(), body.get("shareEnabled").asBoolean(),
                body.get("defaultHours").asInt(), body.get("revision").asLong());
    }
}
