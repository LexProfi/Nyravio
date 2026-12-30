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
import ai.evacortex.nyravio.secret.SecretResolutionService;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.Base64;
import java.util.Optional;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.stereotype.Service;
import tools.jackson.databind.ObjectMapper;

@Service
public class DocumentCitationService {
    public static final String PATH = "/api/corpora/citations/";
    private static final String HMAC = "HmacSHA256";
    private static final Base64.Encoder ENCODE = Base64.getUrlEncoder().withoutPadding();
    private static final Base64.Decoder DECODE = Base64.getUrlDecoder();

    private final ObjectMapper mapper;
    private final VectorSearchService search;
    private final SecretKeySpec key;

    DocumentCitationService(ObjectMapper mapper, VectorSearchService search,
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

    public String link(String tenant, String user, String project, VectorSearchResult hit) {
        int start = hit.sourceOffset();
        int end = start + hit.textContent().codePointCount(0, hit.textContent().length());
        var locator = new DocumentCitationLocator(tenant, user, project, hit.corpusId(), hit.fileId(),
                hit.extractionVersion(), start, end);
        return signedPath(locator);
    }

    public record Source(String fileName, String fileId, String version, String path, int start, int end,
                         java.util.List<Integer> rounds, boolean cited) {}

    /** Resolve all retained references in one authorization pass, without loading excerpts into history. */
    /** Check the bounded history window in one batch, without minting new links. */
    public java.util.Set<ai.evacortex.nyravio.llm.ResponseProvenance.Document> currentEvidence(String tenant, String user, String project,
            java.util.Set<ai.evacortex.nyravio.llm.ResponseProvenance.Document> refs) {
        var ids = refs.stream().map(ai.evacortex.nyravio.llm.ResponseProvenance.Document::chunk)
                .collect(java.util.stream.Collectors.toSet());
        if (ids.isEmpty()) return java.util.Set.of();
        var live = search.revalidateEvidence(tenant, user, project, ids).stream()
                .collect(java.util.stream.Collectors.toMap(DocumentChunkRepository.LiveChunk::getChunkId, c -> c));
        return refs.stream().filter(ref -> valid(live.get(ref.chunk()), ref))
                .collect(java.util.stream.Collectors.toSet());
    }

    private boolean valid(DocumentChunkRepository.LiveChunk chunk,
            ai.evacortex.nyravio.llm.ResponseProvenance.Document ref) {
        return chunk != null && chunk.getExtractionVersion() != null
                && chunk.getExtractionVersion().equals(ref.version()) && chunk.getSourceCodePointOffset() != null
                && ref.length() > 0 && ref.length() <= chunk.getTextContent().codePointCount(0, chunk.getTextContent().length());
    }

    public java.util.List<Source> sources(String tenant, String user, String project,
            java.util.List<ai.evacortex.nyravio.llm.ResponseProvenance.Document> refs) {
        return sources(tenant, user, project, refs, false);
    }

    public java.util.List<Source> sources(String tenant, String user, String project,
            java.util.List<ai.evacortex.nyravio.llm.ResponseProvenance.Document> refs, boolean publication) {
        if (refs.isEmpty()) return java.util.List.of();
        var allowed = new java.util.HashMap<String, DocumentChunkRepository.LiveChunk>();
        var ids = refs.stream().map(ai.evacortex.nyravio.llm.ResponseProvenance.Document::chunk)
                .collect(java.util.stream.Collectors.toSet());
        var live = publication ? search.revalidateEvidence(tenant, user, project, ids, true)
                : search.revalidateEvidence(tenant, user, project, ids);
        live.forEach(c -> allowed.put(c.getChunkId(), c));
        var result = new java.util.ArrayList<Source>();
        for (var ref : refs) {
            var chunk = allowed.get(ref.chunk());
            if (!valid(chunk, ref)) continue;
            int start = chunk.getSourceCodePointOffset();
            var path = signedPath(new DocumentCitationLocator(tenant, user, project, chunk.getCorpusId(),
                    chunk.getFileId(), ref.version(), start, start + ref.length()));
            result.add(new Source(chunk.getFileName(), chunk.getFileId(), ref.version(), path, start, start + ref.length(), ref.rounds(), ref.cited()));
        }
        return result;
    }

    private String signedPath(DocumentCitationLocator locator) {
        byte[] bytes = mapper.writeValueAsBytes(locator);
        return PATH + ENCODE.encodeToString(bytes) + "." + ENCODE.encodeToString(sign(bytes));
    }

    Optional<VectorSearchService.CitationExcerpt> open(String token, String tenant, String user) {
        if (token.length() > 2048) {
            return Optional.empty();
        }
        try {
            int separator = token.indexOf('.');
            if (separator < 0) {
                return Optional.empty();
            }
            byte[] bytes = DECODE.decode(token.substring(0, separator));
            if (!MessageDigest.isEqual(sign(bytes), DECODE.decode(token.substring(separator + 1)))) {
                return Optional.empty();
            }
            var locator = mapper.readValue(bytes, DocumentCitationLocator.class);
            if (!tenant.equals(locator.tenant()) || !user.equals(locator.user())) {
                return Optional.empty();
            }
            return search.openCitation(locator);
        } catch (RuntimeException ex) {
            // Invalid links and unavailable sources have the same externally visible result.
            return Optional.empty();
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
