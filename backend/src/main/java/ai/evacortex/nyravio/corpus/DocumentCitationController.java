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
package ai.evacortex.nyravio.corpus;

import ai.evacortex.nyravio.identity.IdentityProperties;
import ai.evacortex.nyravio.identity.TokenClaims;
import ai.evacortex.nyravio.secret.SecretResolutionService;
import jakarta.servlet.http.HttpServletRequest;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.Base64;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.ObjectMapper;

@RestController
public class DocumentCitationController {
    public static final String PATH = "/api/corpora/citations/";
    private static final String HMAC = "HmacSHA256";
    private static final Base64.Encoder ENCODE = Base64.getUrlEncoder().withoutPadding();
    private static final Base64.Decoder DECODE = Base64.getUrlDecoder();

    private final ObjectMapper mapper;
    private final VectorSearchService search;
    private final SecretKeySpec key;

    DocumentCitationController(ObjectMapper mapper, VectorSearchService search,
                               IdentityProperties properties, SecretResolutionService secrets) {
        this.mapper = mapper;
        this.search = search;
        try {
            var derivation = Mac.getInstance(HMAC);
            derivation.init(new SecretKeySpec(secrets.resolve(properties.signingSecret())
                    .getBytes(StandardCharsets.UTF_8), HMAC));
            key = new SecretKeySpec(derivation.doFinal("nyravio/document-citation/v1"
                    .getBytes(StandardCharsets.UTF_8)), HMAC);
        } catch (GeneralSecurityException ex) {
            throw new IllegalStateException("Cannot initialize document citation signing", ex);
        }
    }

    record Locator(String tenant, String user, String project, String corpus, String file,
                   String version, int start, int end) {}

    public String link(String tenant, String user, String project, VectorSearchResult hit) {
        int start = hit.sourceOffset();
        int end = start + hit.textContent().codePointCount(0, hit.textContent().length());
        var locator = new Locator(tenant, user, project, hit.corpusId(), hit.fileId(),
                hit.extractionVersion(), start, end);
        byte[] bytes = mapper.writeValueAsBytes(locator);
        return PATH + ENCODE.encodeToString(bytes) + "." + ENCODE.encodeToString(sign(bytes));
    }

    @GetMapping(PATH + "{token}")
    public ResponseEntity<?> open(@PathVariable String token, HttpServletRequest request) {
        if (!(request.getAttribute("tokenClaims") instanceof TokenClaims claims)) {
            return ResponseEntity.status(401).build();
        }
        if (token.length() > 2048) {
            return ResponseEntity.notFound().build();
        }
        try {
            int separator = token.indexOf('.');
            if (separator < 0) {
                return ResponseEntity.notFound().build();
            }
            byte[] bytes = DECODE.decode(token.substring(0, separator));
            if (!MessageDigest.isEqual(sign(bytes), DECODE.decode(token.substring(separator + 1)))) {
                return ResponseEntity.notFound().build();
            }
            Locator locator = mapper.readValue(bytes, Locator.class);
            if (!claims.tenantId().equals(locator.tenant()) || !claims.subject().equals(locator.user())) {
                return ResponseEntity.notFound().build();
            }
            return search.openCitation(locator).<ResponseEntity<?>>map(excerpt -> ResponseEntity.ok()
                    .header("Cache-Control", "no-store").body(excerpt))
                    .orElseGet(() -> ResponseEntity.notFound().build());
        } catch (RuntimeException ex) {
            return ResponseEntity.notFound().build();
        }
    }

    private byte[] sign(byte[] bytes) {
        try {
            var mac = Mac.getInstance(HMAC);
            mac.init(key);
            return mac.doFinal(bytes);
        } catch (GeneralSecurityException ex) {
            throw new IllegalStateException("Cannot sign document citation", ex);
        }
    }
}
