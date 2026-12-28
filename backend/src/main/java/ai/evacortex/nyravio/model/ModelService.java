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
package ai.evacortex.nyravio.model;

import ai.evacortex.nyravio.audit.AuditAction;
import ai.evacortex.nyravio.audit.AuditEntry;
import ai.evacortex.nyravio.audit.AuditResourceType;
import ai.evacortex.nyravio.audit.AuditService;
import ai.evacortex.nyravio.common.AdvisoryLockService;
import ai.evacortex.nyravio.error.ConflictException;
import ai.evacortex.nyravio.group.GroupMemberRepository;
import ai.evacortex.nyravio.identity.Role;
import java.time.Instant;
import java.util.Collections;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ModelService {

    private static final Logger log = LoggerFactory.getLogger(ModelService.class);

    private final ModelRepository modelRepository;
    private final GroupMemberRepository groupMemberRepository;
    private final AuditService auditService;
    private final AdvisoryLockService advisoryLockService;
    private final int maxModelsPerTenant;
    private final ModelConnections connections;
    private final ai.evacortex.nyravio.group.GroupRepository groups;
    private final tools.jackson.databind.ObjectMapper mapper;

    public ModelService(ModelRepository modelRepository,
                        GroupMemberRepository groupMemberRepository,
                        AuditService auditService,
                        AdvisoryLockService advisoryLockService,
                        ModelProperties modelProperties, ModelConnections connections,
                        ai.evacortex.nyravio.group.GroupRepository groups,
                        tools.jackson.databind.ObjectMapper mapper) {
        this.mapper = mapper;
        this.groups = groups;
        this.connections = connections;
        this.modelRepository = modelRepository;
        this.groupMemberRepository = groupMemberRepository;
        this.auditService = auditService;
        this.advisoryLockService = advisoryLockService;
        this.maxModelsPerTenant = modelProperties.maxModelsPerTenant();
    }

    @Transactional
    public RegisteredModel createModel(String tenantId, String ownerId,
                                       CreateModelRequest request) {
        advisoryLockService.acquireLock("model_quota", tenantId);
        long count = modelRepository.countByTenantIdAndDeletedFalse(tenantId);
        if (count >= maxModelsPerTenant) {
            throw new ConflictException(
                    "Model limit reached (" + maxModelsPerTenant + " per tenant)");
        }

        if (modelRepository.existsByTenantIdAndDisplayNameAndDeletedFalse(
                tenantId, request.displayName())) {
            throw new ConflictException("Model display name already exists for this tenant");
        }

        RegisteredModel model = new RegisteredModel(tenantId, ownerId,
                request.displayName(), request.baseModelId());
        model.setShortDescription(request.shortDescription());
        model.setLongDescription(request.longDescription());
        String binding = request.providerConnectionId();
        if (binding != null && !binding.isBlank()) {
            advisoryLockService.acquireLock("llm.provider.catalogue", tenantId);
            requireBinding(binding, request.baseModelId());
        }
        model.setProviderConnectionId(binding == null || binding.isBlank() ? null : binding);
        model.configurePrompt(request.promptProfile(), request.customSystemPrompt());
        model.setParameterOverrides(request.parameterOverrides());
        connections.validateCapabilities(binding, ModelCapability.parse(request.capabilities()));
        model.setCapabilities(request.capabilities());
        model.setContextWindow(request.contextWindow());
        model.setMaxOutputTokens(request.maxOutputTokens());
        if (request.visibility() != null) {
            model.setVisibility(request.visibility());
        }
        model.setAccessGroupIds(validateGroups(tenantId, request.accessGroupIds()));
        model.setTags(request.tags());
        model.setPricingInputPerM(request.pricingInputPerM());
        model.setPricingOutputPerM(request.pricingOutputPerM());
        model.setCostTier(request.costTier());
        model.setIconBadge(request.iconBadge());
        model.setMetadata(request.metadata());
        model.setUpdatedBy(ownerId);

        RegisteredModel saved = modelRepository.save(model);

        auditService.record(AuditEntry.builder(tenantId, AuditAction.CREATED,
                        AuditResourceType.MODEL)
                .actorId(ownerId)
                .resourceId(saved.getId())
                .details("{\"displayName\":\"" + escapeJson(request.displayName()) + "\"}")
                .build());

        log.info("Model created (id={}, displayName={}, tenant={})",
                saved.getId(), sanitizeForLog(request.displayName()), tenantId);
        return saved;
    }

    private static final int MAX_LIST_PAGE_SIZE = 500;

    @Transactional(readOnly = true)
    public List<RegisteredModel> listModels(String tenantId, String userId, Role role) {
        return listModelsPaginated(tenantId, userId, role, null, MAX_LIST_PAGE_SIZE, false)
                .content();
    }

    @Transactional(readOnly = true)
    public ModelPage listModelsPaginated(String tenantId, String userId, Role role,
                                          String afterCursor, int pageSize, boolean includeDeleted) {
        int querySize = pageSize + 1;
        boolean isAdmin = role == Role.ADMIN || role == Role.SYSTEM_ADMIN;

        if (includeDeleted && !isAdmin) {
            throw new AccessDeniedException("Only administrators can list deleted models");
        }

        List<RegisteredModel> raw;
        if (afterCursor != null) {
            RegisteredModel cursor = modelRepository.findByIdAndTenantId(afterCursor, tenantId)
                    .orElseThrow(ModelNotFoundException::new);
            if (isAdmin) {
                raw = modelRepository.findPageAfterCursor(
                        tenantId, includeDeleted, cursor.getCreatedAt(), cursor.getId(),
                        PageRequest.of(0, querySize));
            } else {
                raw = modelRepository.findVisiblePageAfterCursor(
                        tenantId, userId, cursor.getCreatedAt(), cursor.getId(),
                        PageRequest.of(0, querySize));
            }
        } else {
            if (isAdmin) {
                raw = modelRepository.findAdminPage(tenantId, includeDeleted,
                        PageRequest.of(0, querySize, Sort.by("createdAt", "id")));
            } else {
                raw = modelRepository.findVisiblePage(
                        tenantId, userId, PageRequest.of(0, querySize));
            }
        }

        boolean hasMore = raw.size() > pageSize;
        List<RegisteredModel> page = hasMore ? raw.subList(0, pageSize) : raw;
        String nextCursorId = hasMore ? page.getLast().getId() : null;
        return new ModelPage(page, nextCursorId, hasMore);
    }

    @Transactional(readOnly = true)
    public RegisteredModel getModel(String id, String tenantId, String userId, Role role) {
        RegisteredModel model = modelRepository.findByIdAndTenantId(id, tenantId)
                .orElseThrow(ModelNotFoundException::new);

        if (model.isDeleted()) {
            throw new ModelNotFoundException();
        }

        if (role != Role.ADMIN && role != Role.SYSTEM_ADMIN) {
            List<String> userGroupIds = groupMemberRepository
                    .findGroupIdsByUserIdAndTenantId(userId, tenantId);
            if (!isVisible(model, userId, userGroupIds)) {
                throw new ModelNotFoundException();
            }
        }

        return model;
    }

    @Transactional
    public RegisteredModel updateModel(String id, String tenantId, String actorId, Role role,
                                       UpdateModelRequest request) {
        advisoryLockService.acquireLock("llm.provider.catalogue", tenantId);
        RegisteredModel model = modelRepository.findByIdAndTenantId(id, tenantId)
                .orElseThrow(ModelNotFoundException::new);

        if (model.isDeleted()) {
            throw new ModelNotFoundException();
        }
        checkLock(model, role, request.locked());

        if (request.displayName() != null) {
            if (request.displayName().isBlank()) {
                throw new IllegalArgumentException("Display name must not be blank");
            }
            if (!request.displayName().equals(model.getDisplayName())) {
                if (modelRepository.existsByTenantIdAndDisplayNameAndDeletedFalse(
                        tenantId, request.displayName())) {
                    throw new ConflictException("Model display name already exists for this tenant");
                }
            }
            model.setDisplayName(request.displayName());
        }
        String originalBase = model.getBaseModelId();
        if (request.baseModelId() != null) {
            if (request.baseModelId().isBlank()) {
                throw new IllegalArgumentException("Base model ID must not be blank");
            }
            model.setBaseModelId(request.baseModelId());
        }
        if (request.shortDescription() != null || request.clears("shortDescription")) {
            model.setShortDescription(request.shortDescription());
        }
        if (request.longDescription() != null || request.clears("longDescription")) {
            model.setLongDescription(request.longDescription());
        }
        String previousBinding = model.getProviderConnectionId();
        if (request.providerConnectionId() != null) {
            model.setProviderConnectionId(request.providerConnectionId().isBlank()
                    ? null : request.providerConnectionId());
        }
        if (request.promptProfile() != null || request.customSystemPrompt() != null) {
            model.configurePrompt(request.promptProfile(), request.customSystemPrompt());
        }
        if (request.parameterOverrides() != null || request.clears("parameterOverrides")) {
            model.setParameterOverrides(request.parameterOverrides());
        }
        if (!java.util.Objects.equals(previousBinding, model.getProviderConnectionId())
                || request.baseModelId() != null && !request.baseModelId().equals(originalBase)) {
            requireBinding(model.getProviderConnectionId(), model.getBaseModelId());
        }
        if (request.capabilities() != null || !java.util.Objects.equals(previousBinding, model.getProviderConnectionId())) {
            var flags = java.util.EnumSet.noneOf(ModelCapability.class);
            flags.addAll(ModelCapability.parse(request.capabilities() == null
                    ? model.getCapabilities() : request.capabilities()));
            // Allow unrelated edits to legacy registrations without silently rewriting their flags.
            if (java.util.Objects.equals(previousBinding, model.getProviderConnectionId())) {
                flags.removeAll(ModelCapability.parse(model.getCapabilities()));
            }
            connections.validateCapabilities(model.getProviderConnectionId(), flags);
        }
        if (request.capabilities() != null) {
            model.setCapabilities(request.capabilities());
        }
        if (request.contextWindow() != null || request.clears("contextWindow")) {
            model.setContextWindow(request.contextWindow());
        }
        if (request.maxOutputTokens() != null || request.clears("maxOutputTokens")) {
            model.setMaxOutputTokens(request.maxOutputTokens());
        }
        if (request.visibility() != null) {
            model.setVisibility(request.visibility());
        }
        if (request.accessGroupIds() != null) {
            model.setAccessGroupIds(validateGroups(tenantId, request.accessGroupIds()));
        }
        if (request.pinned() != null) {
            model.setPinned(request.pinned());
        }
        if (request.displayOrder() != null) {
            model.setDisplayOrder(request.displayOrder());
        }
        if (request.tags() != null || request.clears("tags")) {
            model.setTags(request.tags());
        }
        if (request.pricingInputPerM() != null || request.clears("pricingInputPerM")) {
            model.setPricingInputPerM(request.pricingInputPerM());
        }
        if (request.pricingOutputPerM() != null || request.clears("pricingOutputPerM")) {
            model.setPricingOutputPerM(request.pricingOutputPerM());
        }
        if (request.costTier() != null || request.clears("costTier")) {
            model.setCostTier(request.costTier());
        }
        if (request.iconBadge() != null || request.clears("iconBadge")) {
            model.setIconBadge(request.iconBadge());
        }
        if (request.locked() != null) {
            model.setLocked(request.locked());
        }
        if (request.metadata() != null || request.clears("metadata")) {
            model.setMetadata(request.metadata());
        }
        model.setUpdatedBy(actorId);

        RegisteredModel saved = modelRepository.save(model);

        auditService.record(AuditEntry.builder(tenantId, AuditAction.UPDATED,
                        AuditResourceType.MODEL)
                .actorId(actorId)
                .resourceId(id)
                .build());

        log.info("Model updated (id={}, tenant={})", id, tenantId);
        return saved;
    }

    @Transactional
    public void softDeleteModel(String id, String tenantId, String actorId, Role role) {
        advisoryLockService.acquireLock("llm.provider.catalogue", tenantId);
        RegisteredModel model = modelRepository.findByIdAndTenantId(id, tenantId)
                .orElseThrow(ModelNotFoundException::new);

        if (model.isDeleted()) {
            throw new ModelNotFoundException();
        }
        checkLock(model, role, null);

        if (model.isDefaultModel()) requireDefaultAdministrator(role);
        model.setDeleted(true);
        model.setDeletedAt(Instant.now());
        model.setUpdatedBy(actorId);
        if (model.isDefaultModel()) {
            model.setDefaultModel(false);
        }
        modelRepository.save(model);

        auditService.record(AuditEntry.builder(tenantId, AuditAction.SOFT_DELETED,
                        AuditResourceType.MODEL)
                .actorId(actorId)
                .resourceId(id)
                .details("{\"displayName\":\"" + escapeJson(model.getDisplayName()) + "\"}")
                .build());

        log.info("Model soft-deleted (id={}, displayName={}, tenant={})",
                id, sanitizeForLog(model.getDisplayName()), tenantId);
    }

    @Transactional
    public RegisteredModel restoreModel(String id, String tenantId, String actorId, Role role) {
        advisoryLockService.acquireLock("model_quota", tenantId);
        advisoryLockService.acquireLock("llm.provider.catalogue", tenantId);
        RegisteredModel model = modelRepository.findByIdAndTenantId(id, tenantId)
                .orElseThrow(ModelNotFoundException::new);

        if (!model.isDeleted()) {
            throw new ModelNotFoundException();
        }
        checkLock(model, role, null);

        requireBinding(model.getProviderConnectionId(), model.getBaseModelId());
        connections.validateCapabilities(model.getProviderConnectionId(), ModelCapability.parse(model.getCapabilities()));
        long count = modelRepository.countByTenantIdAndDeletedFalse(tenantId);
        if (count >= maxModelsPerTenant) {
            throw new ConflictException(
                    "Model limit reached (" + maxModelsPerTenant + " per tenant)");
        }

        if (modelRepository.existsByTenantIdAndDisplayNameAndDeletedFalse(
                tenantId, model.getDisplayName())) {
            throw new ConflictException(
                    "Cannot restore: a model with this display name already exists");
        }

        model.setDeleted(false);
        model.setDeletedAt(null);
        model.setUpdatedBy(actorId);
        RegisteredModel saved = modelRepository.save(model);

        auditService.record(AuditEntry.builder(tenantId, AuditAction.RESTORED,
                        AuditResourceType.MODEL)
                .actorId(actorId)
                .resourceId(id)
                .details("{\"displayName\":\"" + escapeJson(model.getDisplayName()) + "\"}")
                .build());

        log.info("Model restored (id={}, displayName={}, tenant={})",
                id, sanitizeForLog(model.getDisplayName()), tenantId);
        return saved;
    }

    @Transactional
    public RegisteredModel setDefaultModel(String id, String tenantId, String actorId, Role role) {
        requireDefaultAdministrator(role);
        // Serialize with edits and deletion, including the first assignment when no default row exists.
        advisoryLockService.acquireLock("llm.provider.catalogue", tenantId);
        RegisteredModel model = modelRepository.findByIdAndTenantId(id, tenantId)
                .orElseThrow(ModelNotFoundException::new);

        if (model.isDeleted()) {
            throw new ModelNotFoundException();
        }

        int cleared = modelRepository.clearOtherDefaults(tenantId, id);
        if (model.isDefaultModel() && cleared == 0) return model;
        model.setDefaultModel(true);
        model.setUpdatedBy(actorId);
        RegisteredModel saved = modelRepository.save(model);

        auditService.recordRequired(AuditEntry.builder(tenantId, AuditAction.UPDATED,
                        AuditResourceType.MODEL)
                .actorId(actorId)
                .resourceId(id)
                .details("{\"action\":\"setDefault\",\"displayName\":\""
                        + escapeJson(model.getDisplayName()) + "\"}")
                .build());

        log.info("Default model set (id={}, displayName={}, tenant={})",
                id, sanitizeForLog(model.getDisplayName()), tenantId);
        return saved;
    }

    /**
     * Finds a visible model by its {@code baseModelId} using DB-side eligibility
     * predicates with deterministic ranking (createdAt ASC, id ASC), LIMIT 1.
     */
    @Transactional(readOnly = true)
    public RegisteredModel getModelByBaseModelId(String tenantId, String baseModelId,
                                                  String userId, Role role) {
        if (role == Role.ADMIN || role == Role.SYSTEM_ADMIN) {
            return modelRepository
                    .findFirstByTenantIdAndBaseModelIdAndDeletedFalseOrderByCreatedAtAsc(
                            tenantId, baseModelId)
                    .orElseThrow(ModelNotFoundException::new);
        }
        List<RegisteredModel> visible = modelRepository.findVisibleByBaseModelId(
                tenantId, baseModelId, userId, PageRequest.of(0, 1));
        if (visible.isEmpty()) {
            throw new ModelNotFoundException();
        }
        return visible.getFirst();
    }

    private boolean isVisible(RegisteredModel model, String userId,
                              List<String> userGroupIds) {
        return switch (model.getVisibility()) {
            case TENANT_WIDE -> true;
            case PRIVATE -> model.getOwnerId().equals(userId);
            case GROUP_RESTRICTED -> {
                List<String> accessGroups = parseJsonArray(model.getAccessGroupIds());
                yield model.getOwnerId().equals(userId)
                        || userGroupIds.stream().anyMatch(accessGroups::contains);
            }
            case OPERATOR_ONLY -> false;
        };
    }

    private static void requireDefaultAdministrator(Role role) {
        if (role != Role.ADMIN && role != Role.SYSTEM_ADMIN) {
            throw new AccessDeniedException("Only administrators can change the organization default");
        }
    }

    private static void checkLock(RegisteredModel model, Role role, Boolean requestedLock) {
        if ((model.isLocked() || Boolean.TRUE.equals(requestedLock))
                && role != Role.ADMIN && role != Role.SYSTEM_ADMIN) {
            throw new AccessDeniedException("Only administrators can manage locked models");
        }
    }

    private void requireBinding(String binding, String model) {
        if (binding != null && !connections.availableBindings().test(binding, model)) {
            throw new ConflictException("Select an enabled connection that allows this model");
        }
    }

    @Transactional
    public RegisteredModel reassign(String tenant, String actor, String id, String expected, int target) {
        advisoryLockService.acquireLock("llm.provider.catalogue", tenant);
        RegisteredModel model = modelRepository.findByIdAndTenantId(id, tenant)
                .orElseThrow(ModelNotFoundException::new);
        if (!expected.equals(model.getProviderConnectionId())) {
            throw new ConflictException("Connection changed. Reload the model list.");
        }
        String binding = Integer.toString(target);
        requireBinding(binding, model.getBaseModelId());
        connections.validateCapabilities(binding, ModelCapability.parse(model.getCapabilities()));
        model.setProviderConnectionId(binding);
        auditService.recordRequired(ai.evacortex.nyravio.audit.AuditEntry.builder(tenant,
                ai.evacortex.nyravio.audit.AuditAction.UPDATED, ai.evacortex.nyravio.audit.AuditResourceType.MODEL)
                .actorId(actor).resourceId(id).build());
        return modelRepository.save(model);
    }

    private String validateGroups(String tenantId, String value) {
        if (value == null || value.isBlank()) return "[]";
        try {
            var array = mapper.readTree(value);
            if (!array.isArray()) throw new IllegalArgumentException();
            var ids = new java.util.LinkedHashSet<String>();
            for (var id : array) {
                if (!id.isString() || !java.util.UUID.fromString(id.asString()).toString().equals(id.asString())) {
                    throw new IllegalArgumentException();
                }
                ids.add(id.asString());
            }
            if (!ids.isEmpty() && groups.countByTenantIdAndIdIn(tenantId, ids) != ids.size()) {
                throw new IllegalArgumentException();
            }
            return mapper.writeValueAsString(ids);
        } catch (tools.jackson.core.JacksonException | IllegalArgumentException invalid) {
            throw new IllegalArgumentException("Select available access groups");
        }
    }

    private static List<String> parseJsonArray(String json) {
        if (json == null || json.isBlank()) {
            return Collections.emptyList();
        }
        String trimmed = json.strip();
        if (!trimmed.startsWith("[") || !trimmed.endsWith("]")) {
            return Collections.emptyList();
        }
        trimmed = trimmed.substring(1, trimmed.length() - 1).strip();
        if (trimmed.isEmpty()) {
            return Collections.emptyList();
        }
        return List.of(trimmed.split(",")).stream()
                .map(s -> s.strip().replaceAll("^\"|\"$", ""))
                .filter(s -> !s.isEmpty())
                .toList();
    }

    private static String sanitizeForLog(String value) {
        if (value == null) return null;
        return value.replace('\n', ' ').replace('\r', ' ');
    }

    private static String escapeJson(String value) {
        if (value == null) return "";
        StringBuilder sb = new StringBuilder(value.length());
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            switch (c) {
                case '"' -> sb.append("\\\"");
                case '\\' -> sb.append("\\\\");
                case '\n' -> sb.append("\\n");
                case '\r' -> sb.append("\\r");
                case '\t' -> sb.append("\\t");
                case '\b' -> sb.append("\\b");
                case '\f' -> sb.append("\\f");
                default -> {
                    if (c < 0x20) {
                        sb.append(String.format("\\u%04x", (int) c));
                    } else {
                        sb.append(c);
                    }
                }
            }
        }
        return sb.toString();
    }
}
