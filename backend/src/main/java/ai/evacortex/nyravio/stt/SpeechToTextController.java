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

import ai.evacortex.nyravio.identity.TokenClaims;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.authentication.InsufficientAuthenticationException;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

@RestController
@RequestMapping("/api/stt")
public class SpeechToTextController {

    private final SpeechToTextService speechToTextService;

    public SpeechToTextController(SpeechToTextService speechToTextService) {
        this.speechToTextService = speechToTextService;
    }

    @org.springframework.web.bind.annotation.GetMapping("/settings")
    public java.util.Map<String, Object> settings(HttpServletRequest request) {
        var claims = requireClaims(request);
        var settings = speechToTextService.settings();
        return java.util.Map.of("enabled", speechToTextService.available(settings),
                "destination", settings.destination(claims.tenantId()),
                "maxDurationSeconds", settings.maxDurationSeconds(),
                "allowedFormats", settings.allowedFormats(),
                "callTimeoutSeconds", settings.callTimeoutSeconds());
    }

    @PostMapping(value = "/transcribe",
                 consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<TranscriptionResponse> transcribe(
            @RequestParam("audio") MultipartFile audio,
            @RequestParam(value = "language", required = false)
                    String language,
            @RequestParam("destination") String destination,
            HttpServletRequest request) {
        var claims = requireClaims(request);
        TranscriptionResponse response =
                speechToTextService.transcribe(audio, language, destination, claims.tenantId());
        return ResponseEntity.ok(response);
    }

    private static TokenClaims requireClaims(HttpServletRequest request) {
        TokenClaims claims =
                (TokenClaims) request.getAttribute("tokenClaims");
        if (claims == null) {
            throw new InsufficientAuthenticationException(
                    "Authentication required");
        }
        return claims;
    }
}
