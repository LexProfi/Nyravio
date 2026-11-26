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
package ai.evacortex.nyravio.prompt;

import ai.evacortex.nyravio.audit.AuditAction;
import ai.evacortex.nyravio.audit.AuditEntry;
import ai.evacortex.nyravio.audit.AuditResourceType;
import ai.evacortex.nyravio.audit.AuditService;
import ai.evacortex.nyravio.common.AdvisoryLockService;
import ai.evacortex.nyravio.project.ProjectMemberRepository;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

@Service
public class PromptLibraryService {

    static final int MAX_PRIVATE_PROMPTS = 500;
    static final int MAX_PROJECT_PROMPTS = 200;
    static final int MAX_TENANT_PROMPTS = 100;
    static final int MAX_FEATURED = 10;
    private static final int MAX_PAGE_SIZE = 100;
    private static final int DEFAULT_PAGE_SIZE = 20;
    static final int MAX_VARIABLES = 20;
    static final int MAX_BODY_SIZE = 50_000;
    static final int MAX_TITLE_LENGTH = 120;
    static final int MAX_CATEGORY_LENGTH = 60;

    private static final Pattern VARIABLE_PATTERN = Pattern.compile("\\{\\{\\s*(\\w+)\\s*}}");

    private final PromptTemplateRepository repository;
    private final ProjectMemberRepository memberRepository;
    private final AuditService auditService;
    private final AdvisoryLockService advisoryLockService;
    private final ObjectMapper objectMapper;

    public PromptLibraryService(PromptTemplateRepository repository,
                                ProjectMemberRepository memberRepository,
                                AuditService auditService,
                                AdvisoryLockService advisoryLockService,
                                ObjectMapper objectMapper) {
        this.repository = repository;
        this.memberRepository = memberRepository;
        this.auditService = auditService;
        this.advisoryLockService = advisoryLockService;
        this.objectMapper = objectMapper;
    }

    @Transactional
    public PromptTemplate createPrompt(String tenantId, String userId,
                                       CreatePromptRequest request) {
        validateComponents(request.systemComponent(), request.userComponent());
        validateBodySize(request.systemComponent(), request.userComponent());

        PromptVisibility visibility = parseVisibility(request.visibility());
        enforceLimit(tenantId, userId, visibility, request.projectId());

        if (visibility == PromptVisibility.PROJECT && request.projectId() == null) {
            throw new IllegalArgumentException("projectId is required for PROJECT visibility");
        }

        PromptTemplate prompt = new PromptTemplate(
                tenantId, userId, request.title().strip(),
                request.systemComponent(), request.userComponent(),
                normalizeCategory(request.category()),
                visibility, request.projectId());

        if (request.description() != null && !request.description().isBlank()) {
            prompt.setDescription(request.description().strip());
        }

        List<PromptVariableDefinition> vars = resolveVariables(
                request.systemComponent(), request.userComponent(), request.variables());
        prompt.setVariables(serializeVariables(vars));

        repository.save(prompt);

        auditService.record(
                AuditEntry.builder(tenantId, AuditAction.PROMPT_CREATED, AuditResourceType.PROMPT)
                        .actorId(userId)
                        .resourceId(prompt.getId())
                        .build());

        return prompt;
    }

    @Transactional
    public PromptTemplate updatePrompt(String tenantId, String userId,
                                       String promptId, UpdatePromptRequest request) {
        PromptTemplate prompt = repository.findByIdAndTenantId(promptId, tenantId)
                .orElse(null);
        if (prompt == null) {
            return null;
        }

        if (!canEdit(prompt, userId)) {
            return null;
        }

        validateComponents(request.systemComponent(), request.userComponent());
        validateBodySize(request.systemComponent(), request.userComponent());

        prompt.setTitle(request.title().strip());
        prompt.setDescription(request.description() != null ? request.description().strip() : null);
        prompt.setSystemComponent(request.systemComponent());
        prompt.setUserComponent(request.userComponent());
        prompt.setCategory(normalizeCategory(request.category()));

        PromptVisibility newVisibility = parseVisibility(request.visibility());
        if (newVisibility == PromptVisibility.TENANT && prompt.getVisibility() != PromptVisibility.TENANT) {
            throw new IllegalArgumentException("Cannot escalate to TENANT visibility without admin privileges");
        }
        if (newVisibility == PromptVisibility.PROJECT && request.projectId() == null) {
            throw new IllegalArgumentException("projectId is required for PROJECT visibility");
        }
        prompt.setVisibility(newVisibility);
        prompt.setProjectId(request.projectId());

        List<PromptVariableDefinition> vars = resolveVariables(
                request.systemComponent(), request.userComponent(), request.variables());
        prompt.setVariables(serializeVariables(vars));

        repository.save(prompt);

        auditService.record(
                AuditEntry.builder(tenantId, AuditAction.PROMPT_UPDATED, AuditResourceType.PROMPT)
                        .actorId(userId)
                        .resourceId(prompt.getId())
                        .build());

        return prompt;
    }

    @Transactional
    public boolean deletePrompt(String tenantId, String userId, String promptId) {
        Optional<PromptTemplate> found = repository.findByIdAndTenantId(promptId, tenantId);
        if (found.isEmpty()) {
            return false;
        }

        PromptTemplate prompt = found.get();
        if (!canDelete(prompt, userId)) {
            return false;
        }

        repository.delete(prompt);

        auditService.record(
                AuditEntry.builder(tenantId, AuditAction.PROMPT_DELETED, AuditResourceType.PROMPT)
                        .actorId(userId)
                        .resourceId(promptId)
                        .build());

        return true;
    }

    @Transactional
    public PromptTemplate duplicatePrompt(String tenantId, String userId, String promptId) {
        Optional<PromptTemplate> found = repository.findByIdAndTenantId(promptId, tenantId);
        if (found.isEmpty()) {
            return null;
        }

        PromptTemplate source = found.get();
        if (!canView(source, userId)) {
            return null;
        }

        enforceLimit(tenantId, userId, PromptVisibility.PRIVATE, null);

        PromptTemplate copy = new PromptTemplate(
                tenantId, userId, source.getTitle(),
                source.getSystemComponent(), source.getUserComponent(),
                source.getCategory(), PromptVisibility.PRIVATE, null);
        copy.setDescription(source.getDescription());
        copy.setVariables(source.getVariables());

        repository.save(copy);

        auditService.record(
                AuditEntry.builder(tenantId, AuditAction.PROMPT_DUPLICATED, AuditResourceType.PROMPT)
                        .actorId(userId)
                        .resourceId(copy.getId())
                        .build());

        return copy;
    }

    @Transactional(readOnly = true)
    public PromptTemplate getPrompt(String tenantId, String userId, String promptId) {
        Optional<PromptTemplate> found = repository.findByIdAndTenantId(promptId, tenantId);
        if (found.isEmpty()) {
            return null;
        }

        PromptTemplate prompt = found.get();
        if (!canView(prompt, userId)) {
            return null;
        }

        return prompt;
    }

    @Transactional(readOnly = true)
    public Page<PromptTemplate> listAccessiblePrompts(String tenantId, String userId,
                                                       String search, String category,
                                                       Pageable pageable) {
        pageable = capPageSize(pageable);
        List<String> projectIds = memberRepository.findProjectIdsByUserIdAndTenantId(userId, tenantId);
        if (projectIds.isEmpty()) {
            projectIds = List.of("__none__");
        }

        boolean hasSearch = search != null && !search.isBlank();
        boolean hasCategory = category != null && !category.isBlank();

        if (hasSearch) {
            return repository.searchAccessible(tenantId, userId, projectIds, search.strip(), pageable);
        }
        if (hasCategory) {
            return repository.findAllAccessibleByCategory(tenantId, userId, projectIds, category, pageable);
        }
        return repository.findAllAccessible(tenantId, userId, projectIds, pageable);
    }

    @Transactional(readOnly = true)
    public List<String> listCategories(String tenantId, String userId) {
        List<String> projectIds = memberRepository.findProjectIdsByUserIdAndTenantId(userId, tenantId);
        if (projectIds.isEmpty()) {
            projectIds = List.of("__none__");
        }
        return repository.findDistinctCategories(tenantId, userId, projectIds);
    }

    @Transactional(readOnly = true)
    public List<PromptTemplate> listFeatured(String tenantId) {
        return repository.findAllByTenantIdAndFeaturedTrueOrderByFeaturedPositionAsc(tenantId);
    }

    @Transactional
    public boolean setFeatured(String tenantId, String userId, ai.evacortex.nyravio.identity.Role role,
                               String promptId, boolean featured) {
        if (role != ai.evacortex.nyravio.identity.Role.ADMIN
                && role != ai.evacortex.nyravio.identity.Role.SYSTEM_ADMIN) {
            throw new IllegalArgumentException("Only administrators can manage featured prompts");
        }
        Optional<PromptTemplate> found = repository.findByIdAndTenantId(promptId, tenantId);
        if (found.isEmpty()) {
            return false;
        }

        PromptTemplate prompt = found.get();
        if (prompt.getVisibility() != PromptVisibility.TENANT) {
            return false;
        }

        if (featured && !prompt.isFeatured()) {
            advisoryLockService.acquireLock("prompt_featured_quota", tenantId);
            long currentCount = repository.countByTenantIdAndFeaturedTrue(tenantId);
            if (currentCount >= MAX_FEATURED) {
                throw new IllegalStateException("Maximum of " + MAX_FEATURED + " featured prompts reached");
            }
            prompt.setFeatured(true);
            prompt.setFeaturedPosition((int) currentCount);
        } else if (!featured && prompt.isFeatured()) {
            prompt.setFeatured(false);
            prompt.setFeaturedPosition(null);
        }

        repository.save(prompt);

        AuditAction action = featured ? AuditAction.PROMPT_FEATURED : AuditAction.PROMPT_UNFEATURED;
        auditService.record(
                AuditEntry.builder(tenantId, action, AuditResourceType.PROMPT)
                        .actorId(userId)
                        .resourceId(promptId)
                        .build());

        return true;
    }

    List<PromptVariableDefinition> parseVariables(String variablesJson) {
        if (variablesJson == null || variablesJson.isBlank() || "[]".equals(variablesJson)) {
            return List.of();
        }
        try {
            return objectMapper.readValue(variablesJson,
                    objectMapper.getTypeFactory().constructCollectionType(List.class, PromptVariableDefinition.class));
        } catch (Exception e) {
            return List.of();
        }
    }

    String serializeVariables(List<PromptVariableDefinition> variables) {
        if (variables == null || variables.isEmpty()) {
            return "[]";
        }
        try {
            return objectMapper.writeValueAsString(variables);
        } catch (Exception e) {
            return "[]";
        }
    }

    List<PromptVariableDefinition> resolveVariables(String systemComponent, String userComponent,
                                                     List<PromptVariableDefinition> provided) {
        List<String> extractedNames = extractVariableNames(systemComponent, userComponent);
        if (extractedNames.isEmpty()) {
            return List.of();
        }

        if (extractedNames.size() > MAX_VARIABLES) {
            throw new IllegalArgumentException("Maximum of " + MAX_VARIABLES + " variables per prompt");
        }

        java.util.Map<String, PromptVariableDefinition> providedMap = new java.util.LinkedHashMap<>();
        if (provided != null) {
            for (PromptVariableDefinition v : provided) {
                if (v.name() != null) {
                    providedMap.put(v.name().toLowerCase(Locale.ROOT), v);
                }
            }
        }

        List<PromptVariableDefinition> resolved = new ArrayList<>(extractedNames.size());
        for (String name : extractedNames) {
            String lowerName = name.toLowerCase(Locale.ROOT);
            PromptVariableDefinition existing = providedMap.get(lowerName);
            if (existing != null) {
                resolved.add(new PromptVariableDefinition(name, existing.label(),
                        existing.description(), existing.defaultValue()));
            } else {
                resolved.add(new PromptVariableDefinition(name, null, null, null));
            }
        }
        return Collections.unmodifiableList(resolved);
    }

    List<String> extractVariableNames(String systemComponent, String userComponent) {
        List<String> names = new ArrayList<>();
        java.util.Set<String> seen = new java.util.LinkedHashSet<>();

        extractFrom(systemComponent, seen, names);
        extractFrom(userComponent, seen, names);

        return Collections.unmodifiableList(names);
    }

    private void extractFrom(String text, java.util.Set<String> seen, List<String> names) {
        if (text == null || text.isEmpty()) {
            return;
        }
        Matcher matcher = VARIABLE_PATTERN.matcher(text);
        while (matcher.find()) {
            String name = matcher.group(1);
            if (seen.add(name.toLowerCase(Locale.ROOT))) {
                names.add(name);
            }
        }
    }

    private void validateComponents(String systemComponent, String userComponent) {
        boolean hasSystem = systemComponent != null && !systemComponent.isBlank();
        boolean hasUser = userComponent != null && !userComponent.isBlank();
        if (!hasSystem && !hasUser) {
            throw new IllegalArgumentException("At least one of systemComponent or userComponent must be present");
        }
    }

    private void validateBodySize(String systemComponent, String userComponent) {
        int totalSize = (systemComponent != null ? systemComponent.length() : 0)
                + (userComponent != null ? userComponent.length() : 0);
        if (totalSize > MAX_BODY_SIZE) {
            throw new IllegalArgumentException(
                    "Combined prompt body exceeds maximum of " + MAX_BODY_SIZE + " characters");
        }
    }

    private PromptVisibility parseVisibility(String visibility) {
        if (visibility == null || visibility.isBlank()) {
            return PromptVisibility.PRIVATE;
        }
        try {
            return PromptVisibility.valueOf(visibility.toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            return PromptVisibility.PRIVATE;
        }
    }

    private String normalizeCategory(String category) {
        if (category == null || category.isBlank()) {
            return null;
        }
        String stripped = category.strip();
        if (stripped.length() > MAX_CATEGORY_LENGTH) {
            stripped = stripped.substring(0, MAX_CATEGORY_LENGTH);
        }
        return stripped;
    }

    private void enforceLimit(String tenantId, String userId,
                              PromptVisibility visibility, String projectId) {
        switch (visibility) {
            case PRIVATE -> {
                advisoryLockService.acquireLock("prompt_quota", tenantId, userId);
                long count = repository.countByTenantIdAndOwnerIdAndVisibility(
                        tenantId, userId, PromptVisibility.PRIVATE);
                if (count >= MAX_PRIVATE_PROMPTS) {
                    throw new IllegalStateException(
                            "Maximum of " + MAX_PRIVATE_PROMPTS + " private prompts reached");
                }
            }
            case PROJECT -> {
                if (projectId != null) {
                    advisoryLockService.acquireLock("prompt_project_quota", tenantId, projectId);
                    long count = repository.countByTenantIdAndProjectIdAndVisibility(
                            tenantId, projectId, PromptVisibility.PROJECT);
                    if (count >= MAX_PROJECT_PROMPTS) {
                        throw new IllegalStateException(
                                "Maximum of " + MAX_PROJECT_PROMPTS + " prompts per project reached");
                    }
                }
            }
            case TENANT -> {
                advisoryLockService.acquireLock("prompt_tenant_quota", tenantId);
                long count = repository.countByTenantIdAndVisibility(
                        tenantId, PromptVisibility.TENANT);
                if (count >= MAX_TENANT_PROMPTS) {
                    throw new IllegalStateException(
                            "Maximum of " + MAX_TENANT_PROMPTS + " tenant prompts reached");
                }
            }
        }
    }

    private boolean canEdit(PromptTemplate prompt, String userId) {
        return switch (prompt.getVisibility()) {
            case PRIVATE -> prompt.getOwnerId().equals(userId);
            case PROJECT -> prompt.getOwnerId().equals(userId)
                    || memberRepository.existsByProjectIdAndUserId(prompt.getProjectId(), userId);
            case TENANT -> false;
        };
    }

    private boolean canDelete(PromptTemplate prompt, String userId) {
        return prompt.getOwnerId().equals(userId);
    }

    private boolean canView(PromptTemplate prompt, String userId) {
        return switch (prompt.getVisibility()) {
            case PRIVATE -> prompt.getOwnerId().equals(userId);
            case PROJECT -> prompt.getOwnerId().equals(userId)
                    || (prompt.getProjectId() != null
                    && memberRepository.existsByProjectIdAndUserId(prompt.getProjectId(), userId));
            case TENANT -> true;
        };
    }

    private static Pageable capPageSize(Pageable pageable) {
        int size = pageable.getPageSize();
        if (size > MAX_PAGE_SIZE) {
            size = DEFAULT_PAGE_SIZE;
        }
        return PageRequest.of(pageable.getPageNumber(), size);
    }
}
