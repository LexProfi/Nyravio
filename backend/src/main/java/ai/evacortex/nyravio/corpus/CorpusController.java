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

import ai.evacortex.nyravio.identity.TokenClaims;
import ai.evacortex.nyravio.upload.FileUpload;
import ai.evacortex.nyravio.upload.FileUploadResponse;
import ai.evacortex.nyravio.upload.FileUploadService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import java.util.List;
import java.util.Map;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

@RestController
@RequestMapping("/api/corpora")
public class CorpusController {

    private final CorpusService corpusService;
    private final FileUploadService fileUploadService;
    private final VectorSearchService vectorSearchService;

    public CorpusController(CorpusService corpusService, FileUploadService fileUploadService,
                            VectorSearchService vectorSearchService) {
        this.corpusService = corpusService;
        this.fileUploadService = fileUploadService;
        this.vectorSearchService = vectorSearchService;
    }

    @PostMapping
    public ResponseEntity<CorpusResponse> createCorpus(
            @Valid @RequestBody CreateCorpusRequest body,
            HttpServletRequest request) {
        TokenClaims claims = requireClaims(request);
        if (claims == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        Corpus corpus = corpusService.createCorpus(
                claims.tenantId(), claims.subject(), claims.role(), body);
        return ResponseEntity.status(HttpStatus.CREATED).body(CorpusResponse.from(corpus));
    }

    @GetMapping
    public ResponseEntity<Page<CorpusResponse>> listCorpora(
            @RequestParam(required = false) String scope,
            @RequestParam(required = false) String search,
            @RequestParam(required = false) String projectId,
            Pageable pageable,
            HttpServletRequest request) {
        TokenClaims claims = requireClaims(request);
        if (claims == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }

        CorpusScope parsedScope = parseScope(scope);
        if (parsedScope == CorpusScope.TENANT_SHARED) {
            return ResponseEntity.ok(
                    corpusService.listTenantSharedCorpora(claims.tenantId(), search, pageable));
        }
        if (parsedScope == CorpusScope.PROJECT_PRIVATE && projectId != null) {
            return ResponseEntity.ok(
                    corpusService.listProjectCorpora(
                            claims.tenantId(), claims.subject(), claims.role(),
                            projectId, search, pageable));
        }
        return ResponseEntity.ok(
                corpusService.listUserCorpora(
                        claims.tenantId(), claims.subject(), search, pageable));
    }

    @GetMapping("/admin")
    public ResponseEntity<Page<CorpusResponse>> listCorporaAdmin(
            @RequestParam(required = false) String search,
            Pageable pageable,
            HttpServletRequest request) {
        TokenClaims claims = requireClaims(request);
        if (claims == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        return ResponseEntity.ok(
                corpusService.listTenantSharedCorporaAdmin(
                        claims.tenantId(), claims.subject(), claims.role(),
                        search, pageable));
    }

    @GetMapping("/knowledge-sources")
    public ResponseEntity<List<KnowledgeSourceResponse>> getKnowledgeSources(
            @RequestParam(required = false) String projectId,
            HttpServletRequest request) {
        TokenClaims claims = requireClaims(request);
        if (claims == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        List<Corpus> corpora = vectorSearchService.resolveAccessibleCorpora(
                claims.tenantId(), claims.subject(), projectId);
        List<KnowledgeSourceResponse> sources = corpora.stream()
                .map(KnowledgeSourceResponse::from)
                .toList();
        return ResponseEntity.ok(sources);
    }

    @GetMapping("/{corpusId}")
    public ResponseEntity<CorpusResponse> getCorpus(
            @PathVariable String corpusId,
            HttpServletRequest request) {
        TokenClaims claims = requireClaims(request);
        if (claims == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        CorpusResponse response = corpusService.getCorpusWithStats(
                claims.tenantId(), claims.subject(), claims.role(), corpusId);
        if (response == null) {
            return ResponseEntity.notFound().build();
        }
        return ResponseEntity.ok(response);
    }

    @PutMapping("/{corpusId}")
    public ResponseEntity<CorpusResponse> updateCorpus(
            @PathVariable String corpusId,
            @Valid @RequestBody UpdateCorpusRequest body,
            HttpServletRequest request) {
        TokenClaims claims = requireClaims(request);
        if (claims == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        Corpus corpus = corpusService.updateCorpus(
                claims.tenantId(), claims.subject(), claims.role(), corpusId, body);
        if (corpus == null) {
            return ResponseEntity.notFound().build();
        }
        return ResponseEntity.ok(CorpusResponse.from(corpus));
    }

    @DeleteMapping("/{corpusId}")
    public ResponseEntity<Void> deleteCorpus(
            @PathVariable String corpusId,
            HttpServletRequest request) {
        TokenClaims claims = requireClaims(request);
        if (claims == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        boolean deleted = corpusService.deleteCorpus(
                claims.tenantId(), claims.subject(), claims.role(), corpusId);
        if (!deleted) {
            return ResponseEntity.notFound().build();
        }
        return ResponseEntity.noContent().build();
    }

    @PutMapping("/{corpusId}/enabled")
    public ResponseEntity<Map<String, Boolean>> toggleEnabled(
            @PathVariable String corpusId,
            @RequestBody Map<String, Boolean> body,
            HttpServletRequest request) {
        TokenClaims claims = requireClaims(request);
        if (claims == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        Boolean enabled = body.get("enabled");
        if (enabled == null) {
            return ResponseEntity.badRequest().build();
        }
        Corpus corpus = corpusService.toggleEnabled(
                claims.tenantId(), claims.subject(), claims.role(), corpusId, enabled);
        if (corpus == null) {
            return ResponseEntity.notFound().build();
        }
        return ResponseEntity.ok(Map.of("enabled", corpus.isEnabled()));
    }

    @PostMapping(value = "/{corpusId}/files", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<CorpusFileResponse> uploadFileToCorpus(
            @PathVariable String corpusId,
            @RequestParam("file") MultipartFile file,
            HttpServletRequest request) {
        TokenClaims claims = requireClaims(request);
        if (claims == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        // Verify write access before uploading to avoid orphaned files
        corpusService.getCorpusForWrite(
                claims.tenantId(), claims.subject(), claims.role(), corpusId);
        FileUploadResponse uploadResponse = fileUploadService.upload(
                file, claims.tenantId(), claims.subject());
        FileUpload assigned = corpusService.assignFileToCorpus(
                claims.tenantId(), claims.subject(), claims.role(),
                uploadResponse.id(), corpusId);
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(CorpusFileResponse.from(assigned));
    }

    @GetMapping("/{corpusId}/files")
    public ResponseEntity<Page<CorpusFileResponse>> listCorpusFiles(
            @PathVariable String corpusId,
            Pageable pageable,
            HttpServletRequest request) {
        TokenClaims claims = requireClaims(request);
        if (claims == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        Page<CorpusFileResponse> page = corpusService.listCorpusFiles(
                claims.tenantId(), claims.subject(), claims.role(), corpusId, pageable)
                .map(CorpusFileResponse::from);
        return ResponseEntity.ok(page);
    }

    @PostMapping("/{corpusId}/files/{fileId}/assign")
    public ResponseEntity<CorpusFileResponse> assignFile(
            @PathVariable String corpusId,
            @PathVariable String fileId,
            HttpServletRequest request) {
        TokenClaims claims = requireClaims(request);
        if (claims == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        FileUpload file = corpusService.assignFileToCorpus(
                claims.tenantId(), claims.subject(), claims.role(), fileId, corpusId);
        return ResponseEntity.ok(CorpusFileResponse.from(file));
    }

    @PostMapping("/{corpusId}/files/{fileId}/reingest")
    public ResponseEntity<Void> reingestFile(
            @PathVariable String corpusId,
            @PathVariable String fileId,
            HttpServletRequest request) {
        TokenClaims claims = requireClaims(request);
        if (claims == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        corpusService.reingestFile(
                claims.tenantId(), claims.subject(), claims.role(), corpusId, fileId);
        return ResponseEntity.accepted().build();
    }

    @DeleteMapping("/{corpusId}/files/{fileId}")
    public ResponseEntity<Void> deleteFileFromCorpus(
            @PathVariable String corpusId,
            @PathVariable String fileId,
            HttpServletRequest request) {
        TokenClaims claims = requireClaims(request);
        if (claims == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        corpusService.deleteFileFromCorpus(
                claims.tenantId(), claims.subject(), claims.role(), corpusId, fileId);
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/{corpusId}/files/{fileId}/status")
    public ResponseEntity<FileIngestionStatusResponse> getFileStatus(
            @PathVariable String corpusId,
            @PathVariable String fileId,
            HttpServletRequest request) {
        TokenClaims claims = requireClaims(request);
        if (claims == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        FileIngestionStatusResponse status = corpusService.getFileIngestionStatus(
                claims.tenantId(), claims.subject(), claims.role(), corpusId, fileId);
        return ResponseEntity.ok(status);
    }

    @GetMapping("/{corpusId}/search")
    public ResponseEntity<SemanticSearchResponse> searchCorpus(
            @PathVariable String corpusId,
            @RequestParam String q,
            @RequestParam(defaultValue = "10") int maxResults,
            HttpServletRequest request) {
        TokenClaims claims = requireClaims(request);
        if (claims == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        VectorSearchResponse response;
        try {
            response = vectorSearchService.searchManagedCorpus(claims.tenantId(), claims.subject(),
                    claims.role(), corpusId, q, Math.min(Math.max(maxResults, 1), 50));
        } catch (ai.evacortex.nyravio.error.EntityNotFoundException e) {
            return ResponseEntity.notFound().build();
        }
        List<SemanticSearchResponse.Hit> hits = response.results().stream()
                .map(r -> new SemanticSearchResponse.Hit(r.chunkId(), r.fileId(), r.corpusId(),
                        r.chunkIndex(), r.textContent(), r.similarity(), r.fileName(),
                        r.lexicalRank(), r.fusionScore()))
                .toList();
        return ResponseEntity.ok(new SemanticSearchResponse(hits, hits.size(), q,
                response.status().name().toLowerCase(java.util.Locale.ROOT), response.diagnostic()));
    }

    @GetMapping("/{corpusId}/files/{fileId}/chunks")
    public ResponseEntity<Page<DocumentChunkResponse>> listFileChunks(
            @PathVariable String corpusId,
            @PathVariable String fileId,
            Pageable pageable,
            HttpServletRequest request) {
        TokenClaims claims = requireClaims(request);
        if (claims == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        Page<DocumentChunkResponse> page = corpusService.listFileChunks(
                claims.tenantId(), claims.subject(), claims.role(),
                corpusId, fileId, pageable)
                .map(c -> new DocumentChunkResponse(
                        c.getId(), c.getChunkIndex(), c.getTextContent(),
                        c.getCharLength()));
        return ResponseEntity.ok(page);
    }

    private static TokenClaims requireClaims(HttpServletRequest request) {
        return (TokenClaims) request.getAttribute("tokenClaims");
    }

    private static CorpusScope parseScope(String scope) {
        if (scope == null || scope.isBlank()) {
            return null;
        }
        try {
            return CorpusScope.valueOf(scope.toUpperCase(java.util.Locale.ROOT));
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    @GetMapping("/{corpusId}/project-access")
    public ResponseEntity<Page<ProjectGrantView>> grants(@PathVariable String corpusId,
            Pageable page, HttpServletRequest request) {
        TokenClaims claims = requireClaims(request);
        if (claims == null) return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        return ResponseEntity.ok(corpusService.grants(claims.tenantId(), claims.subject(), corpusId, page));
    }
}
