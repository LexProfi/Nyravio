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
package ai.evacortex.nyravio.folder;

import ai.evacortex.nyravio.audit.AuditAction;
import ai.evacortex.nyravio.audit.AuditEntry;
import ai.evacortex.nyravio.audit.AuditResourceType;
import ai.evacortex.nyravio.audit.AuditService;
import ai.evacortex.nyravio.common.AdvisoryLockService;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Queue;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

@Service
public class FolderService {

    private static final Logger log = LoggerFactory.getLogger(FolderService.class);
    private static final TypeReference<List<FolderItem>> ITEM_LIST_TYPE =
            new TypeReference<>() {};
    private static final int MAX_ITEMS_JSON_LENGTH = 65_536;
    private static final int MAX_DATA_JSON_LENGTH = 65_536;
    private static final int MAX_META_JSON_LENGTH = 16_384;

    private final FolderRepository folderRepository;
    private final FolderMemberRepository memberRepository;
    private final AuditService auditService;
    private final AdvisoryLockService advisoryLockService;
    private final FolderProperties properties;
    private final ObjectMapper objectMapper;

    public FolderService(FolderRepository folderRepository,
                         FolderMemberRepository memberRepository,
                         AuditService auditService,
                         AdvisoryLockService advisoryLockService,
                         FolderProperties properties,
                         ObjectMapper objectMapper) {
        this.folderRepository = folderRepository;
        this.memberRepository = memberRepository;
        this.auditService = auditService;
        this.advisoryLockService = advisoryLockService;
        this.properties = properties;
        this.objectMapper = objectMapper;
    }

    @Transactional
    public Folder createFolder(String tenantId, String ownerId,
                               String name, String parentFolderId, Integer position) {
        advisoryLockService.acquireLock("folder_quota", tenantId, ownerId);
        long count = folderRepository.countByTenantIdAndOwnerId(tenantId, ownerId);
        if (count >= properties.maxFoldersPerUser()) {
            throw new FolderLimitExceededException(
                    "folders per user", properties.maxFoldersPerUser());
        }

        if (parentFolderId != null && !parentFolderId.isBlank()) {
            List<Folder> allFolders = folderRepository
                    .findAllByTenantIdAndOwnerId(tenantId, ownerId);
            Folder parent = findOwnedFolder(allFolders, parentFolderId, ownerId);
            int parentDepth = calculateDepth(parent.getId(), buildIndex(allFolders));
            if (parentDepth + 1 > properties.maxDepth()) {
                throw new FolderDepthExceededException(
                        properties.maxDepth(), parentDepth + 1);
            }
        } else {
            parentFolderId = null;
        }

        Folder folder = new Folder(tenantId, ownerId, name);
        folder.setParentFolderId(parentFolderId);
        if (position != null) {
            folder.setPosition(position);
        }
        folderRepository.save(folder);

        log.info("Folder created: id={}, tenant={}", folder.getId(), tenantId);
        auditService.record(AuditEntry.builder(
                        tenantId, AuditAction.CREATED, AuditResourceType.FOLDER)
                .actorId(ownerId)
                .resourceId(folder.getId())
                .details("{\"name\":\"" + escapeJson(name) + "\"}")
                .build());
        return folder;
    }

    @Transactional(readOnly = true)
    public Folder getFolder(String id, String tenantId, String ownerId) {
        Folder folder = requireFolder(id, tenantId, ownerId);
        folder.setItems(serializeMembersToItemsJson(folder.getId()));
        return folder;
    }

    @Transactional(readOnly = true)
    public List<Folder> listFolders(String tenantId, String ownerId) {
        List<Folder> folders = folderRepository.findAllByTenantIdAndOwnerId(tenantId, ownerId);
        if (folders.isEmpty()) return folders;
        List<String> folderIds = folders.stream().map(Folder::getId).toList();
        List<FolderMember> allMembers = memberRepository
                .findAllByFolderIdInOrderByFolderIdAscPositionAscAddedAtAsc(folderIds);
        Map<String, List<FolderMember>> membersByFolder = new HashMap<>();
        for (FolderMember m : allMembers) {
            membersByFolder.computeIfAbsent(m.getFolderId(), k -> new ArrayList<>()).add(m);
        }
        for (Folder folder : folders) {
            List<FolderMember> members = membersByFolder.getOrDefault(
                    folder.getId(), List.of());
            List<FolderItem> items = members.stream()
                    .map(m -> new FolderItem(m.getItemType(), m.getItemId()))
                    .toList();
            folder.setItems(serializeItems(items));
        }
        return folders;
    }

    @Transactional
    public Folder updateFolder(String id, String tenantId, String ownerId,
                               String name, String parentFolderId,
                               boolean moveToRoot,
                               Integer position, Boolean expanded,
                               String items, String data, String meta) {
        Folder folder = requireFolder(id, tenantId, ownerId);

        if (name != null && !name.isBlank()) {
            folder.setName(name);
        }

        if (moveToRoot) {
            folder.setParentFolderId(null);
        } else if (parentFolderId != null && !parentFolderId.isBlank()) {
            reparent(folder, parentFolderId, tenantId, ownerId);
        }

        if (position != null) {
            folder.setPosition(position);
        }
        if (expanded != null) {
            folder.setExpanded(expanded);
        }
        if (items != null) {
            validateJsonField(items, "items", MAX_ITEMS_JSON_LENGTH);
            List<FolderItem> parsedItems = parseItems(items);
            if (parsedItems.size() > properties.maxItemsPerFolder()) {
                throw new FolderLimitExceededException(
                        "items per folder", properties.maxItemsPerFolder());
            }
            syncFolderMembers(folder.getId(), tenantId, ownerId, parsedItems);
            folder.setItems(serializeMembersToItemsJson(folder.getId()));
        }
        if (data != null) {
            validateJsonField(data, "data", MAX_DATA_JSON_LENGTH);
            folder.setData(data);
        }
        if (meta != null) {
            validateJsonField(meta, "meta", MAX_META_JSON_LENGTH);
            folder.setMeta(meta);
        }

        folderRepository.save(folder);
        log.info("Folder updated: id={}, tenant={}", id, tenantId);
        auditService.record(AuditEntry.builder(
                        tenantId, AuditAction.UPDATED, AuditResourceType.FOLDER)
                .actorId(ownerId)
                .resourceId(id)
                .build());
        return folder;
    }

    @Transactional
    public void deleteFolder(String id, String tenantId, String ownerId) {
        Folder folder = requireFolder(id, tenantId, ownerId);
        List<Folder> allFolders = folderRepository
                .findAllByTenantIdAndOwnerId(tenantId, ownerId);
        List<String> subtreeIds = collectSubtreeIds(id, allFolders);

        for (String subtreeId : subtreeIds) {
            auditService.record(AuditEntry.builder(
                            tenantId, AuditAction.DELETED, AuditResourceType.FOLDER)
                    .actorId(ownerId)
                    .resourceId(subtreeId)
                    .build());
        }

        folderRepository.delete(folder);
        log.info("Folder deleted (subtree size={}): id={}, tenant={}",
                subtreeIds.size(), id, tenantId);
    }

    @Transactional
    public Folder addItem(String folderId, String tenantId, String ownerId,
                          String itemType, String itemId) {
        Folder folder = requireFolder(folderId, tenantId, ownerId);

        // Deterministic two-folder lock: if the item is currently in a
        // different folder, lock both source and target in lexicographic
        // order to prevent deadlocks during concurrent moves.
        var existingMember = memberRepository.findByItemIdAndTenantIdAndOwnerId(
                itemId, tenantId, ownerId);
        String sourceFolderId = existingMember.map(FolderMember::getFolderId).orElse(null);
        if (sourceFolderId != null && !sourceFolderId.equals(folderId)) {
            String first = folderId.compareTo(sourceFolderId) < 0 ? folderId : sourceFolderId;
            String second = first.equals(folderId) ? sourceFolderId : folderId;
            advisoryLockService.acquireLock("folder_items", first);
            advisoryLockService.acquireLock("folder_items", second);
        } else {
            advisoryLockService.acquireLock("folder_items", folderId);
        }

        if (memberRepository.findByFolderIdAndItemId(folderId, itemId).isPresent()) {
            folder.setItems(serializeMembersToItemsJson(folderId));
            return folder;
        }

        long count = memberRepository.countByFolderId(folderId);
        if (count >= properties.maxItemsPerFolder()) {
            throw new FolderLimitExceededException(
                    "items per folder", properties.maxItemsPerFolder());
        }

        memberRepository.deleteByItemIdAndTenantIdAndOwnerIdAndItemType(
                itemId, tenantId, ownerId, itemType);

        FolderMember newMember = new FolderMember(folderId, itemId, itemType, tenantId, ownerId);
        newMember.setPosition((int) count);
        memberRepository.save(newMember);
        folder.setItems(serializeMembersToItemsJson(folderId));

        log.info("Item added to folder: folderId={}, itemType={}, itemId={}",
                folderId, sanitizeForLog(itemType), sanitizeForLog(itemId));
        auditService.record(AuditEntry.builder(
                        tenantId, AuditAction.UPDATED, AuditResourceType.FOLDER)
                .actorId(ownerId)
                .resourceId(folderId)
                .details("{\"action\":\"item_added\",\"itemType\":\""
                        + escapeJson(itemType) + "\",\"itemId\":\""
                        + escapeJson(itemId) + "\"}")
                .build());
        return folder;
    }

    @Transactional
    public Folder removeItem(String folderId, String tenantId, String ownerId,
                             String itemType, String itemId) {
        Folder folder = requireFolder(folderId, tenantId, ownerId);
        advisoryLockService.acquireLock("folder_items", folderId);

        int deleted = memberRepository.deleteByFolderIdAndItemIdAndItemType(
                folderId, itemId, itemType);
        if (deleted > 0) {
            folder.setItems(serializeMembersToItemsJson(folderId));
            log.info("Item removed from folder: folderId={}, itemType={}, itemId={}",
                    folderId, sanitizeForLog(itemType), sanitizeForLog(itemId));
            auditService.record(AuditEntry.builder(
                            tenantId, AuditAction.UPDATED, AuditResourceType.FOLDER)
                    .actorId(ownerId)
                    .resourceId(folderId)
                    .details("{\"action\":\"item_removed\",\"itemType\":\""
                            + escapeJson(itemType) + "\",\"itemId\":\""
                            + escapeJson(itemId) + "\"}")
                    .build());
        }
        return folder;
    }

    private Folder requireFolder(String id, String tenantId, String ownerId) {
        Folder folder = folderRepository.findByIdAndTenantId(id, tenantId)
                .orElseThrow(FolderNotFoundException::new);
        if (!folder.getOwnerId().equals(ownerId)) {
            throw new FolderNotFoundException();
        }
        return folder;
    }

    private void reparent(Folder folder, String newParentId,
                          String tenantId, String ownerId) {
        List<Folder> allFolders = folderRepository
                .findAllByTenantIdAndOwnerId(tenantId, ownerId);
        Folder parent = findOwnedFolder(allFolders, newParentId, ownerId);
        Map<String, Folder> index = buildIndex(allFolders);

        detectCycle(folder.getId(), newParentId, index);

        int parentDepth = calculateDepth(parent.getId(), index);
        int subtreeMaxRelativeDepth = calculateMaxSubtreeDepth(
                folder.getId(), index);
        int resultingDepth = parentDepth + subtreeMaxRelativeDepth;
        if (resultingDepth > properties.maxDepth()) {
            throw new FolderDepthExceededException(
                    properties.maxDepth(), resultingDepth);
        }

        folder.setParentFolderId(newParentId);
    }

    static int calculateDepth(String folderId, Map<String, Folder> index) {
        int depth = 1;
        String current = folderId;
        while (current != null) {
            Folder f = index.get(current);
            if (f == null || f.getParentFolderId() == null) {
                break;
            }
            current = f.getParentFolderId();
            depth++;
        }
        return depth;
    }

    static void detectCycle(String folderId, String newParentId,
                            Map<String, Folder> index) {
        String current = newParentId;
        int safetyBound = index.size() + 1;
        int steps = 0;
        while (current != null && steps < safetyBound) {
            if (current.equals(folderId)) {
                throw new FolderCycleDetectedException(folderId, newParentId);
            }
            Folder f = index.get(current);
            if (f == null) {
                break;
            }
            current = f.getParentFolderId();
            steps++;
        }
    }

    static int calculateMaxSubtreeDepth(String folderId,
                                        Map<String, Folder> index) {
        Map<String, List<String>> childrenMap = new HashMap<>();
        for (Folder f : index.values()) {
            if (f.getParentFolderId() != null) {
                childrenMap.computeIfAbsent(f.getParentFolderId(),
                        k -> new ArrayList<>()).add(f.getId());
            }
        }

        int maxDepth = 1;
        Queue<String> queue = new ArrayDeque<>();
        Queue<Integer> depths = new ArrayDeque<>();
        queue.add(folderId);
        depths.add(1);

        while (!queue.isEmpty()) {
            String current = queue.poll();
            int currentDepth = depths.poll();
            maxDepth = Math.max(maxDepth, currentDepth);

            List<String> children = childrenMap.get(current);
            if (children != null) {
                for (String child : children) {
                    queue.add(child);
                    depths.add(currentDepth + 1);
                }
            }
        }
        return maxDepth;
    }

    static List<String> collectSubtreeIds(String folderId,
                                          List<Folder> allFolders) {
        Map<String, List<String>> childrenMap = new HashMap<>();
        for (Folder f : allFolders) {
            if (f.getParentFolderId() != null) {
                childrenMap.computeIfAbsent(f.getParentFolderId(),
                        k -> new ArrayList<>()).add(f.getId());
            }
        }

        List<String> result = new ArrayList<>();
        Queue<String> queue = new ArrayDeque<>();
        queue.add(folderId);
        while (!queue.isEmpty()) {
            String current = queue.poll();
            result.add(current);
            List<String> children = childrenMap.get(current);
            if (children != null) {
                queue.addAll(children);
            }
        }
        return result;
    }

    private static Map<String, Folder> buildIndex(List<Folder> folders) {
        Map<String, Folder> index = new HashMap<>(folders.size());
        for (Folder f : folders) {
            index.put(f.getId(), f);
        }
        return index;
    }

    private static Folder findOwnedFolder(List<Folder> folders,
                                          String folderId, String ownerId) {
        for (Folder f : folders) {
            if (f.getId().equals(folderId) && f.getOwnerId().equals(ownerId)) {
                return f;
            }
        }
        throw new FolderNotFoundException();
    }

    private String serializeMembersToItemsJson(String folderId) {
        List<FolderMember> members =
                memberRepository.findAllByFolderIdOrderByPositionAscAddedAtAsc(folderId);
        List<FolderItem> items = members.stream()
                .map(m -> new FolderItem(m.getItemType(), m.getItemId()))
                .toList();
        return serializeItems(items);
    }

    private void syncFolderMembers(String folderId, String tenantId,
                                   String ownerId, List<FolderItem> desiredItems) {
        advisoryLockService.acquireLock("folder_items", folderId);
        List<FolderMember> existing = memberRepository
                .findAllByFolderIdOrderByPositionAscAddedAtAsc(folderId);
        Map<String, FolderMember> currentById = new LinkedHashMap<>();
        for (FolderMember m : existing) {
            currentById.put(m.getItemId(), m);
        }
        Set<String> desiredIds = new HashSet<>();
        for (FolderItem item : desiredItems) {
            desiredIds.add(item.id());
        }
        // Remove items no longer desired.
        for (FolderMember m : existing) {
            if (!desiredIds.contains(m.getItemId())) {
                memberRepository.delete(m);
            }
        }
        // Add new items and update positions for existing ones.
        int position = 0;
        for (FolderItem item : desiredItems) {
            FolderMember current = currentById.get(item.id());
            if (current != null) {
                if (current.getPosition() != position) {
                    current.setPosition(position);
                    memberRepository.save(current);
                }
            } else {
                memberRepository.deleteByItemIdAndTenantIdAndOwnerIdAndItemType(
                        item.id(), tenantId, ownerId, item.type());
                FolderMember newMember = new FolderMember(
                        folderId, item.id(), item.type(), tenantId, ownerId);
                newMember.setPosition(position);
                memberRepository.save(newMember);
            }
            position++;
        }
    }

    List<FolderItem> parseItems(String itemsJson) {
        if (itemsJson == null || itemsJson.isBlank()) {
            return new ArrayList<>();
        }
        List<FolderItem> items;
        try {
            items = new ArrayList<>(objectMapper.readValue(itemsJson, ITEM_LIST_TYPE));
        } catch (Exception e) {
            throw new IllegalArgumentException(
                    "Invalid folder items JSON: " + e.getMessage());
        }
        Set<String> seen = new HashSet<>();
        for (FolderItem item : items) {
            if (item.id() == null || item.id().isBlank()) {
                throw new IllegalArgumentException("Folder item ID must not be empty");
            }
            if (item.type() == null || item.type().isBlank()) {
                throw new IllegalArgumentException("Folder item type must not be empty");
            }
            if (item.id().length() > 255) {
                throw new IllegalArgumentException("Folder item ID exceeds maximum length");
            }
            if (item.type().length() > 50) {
                throw new IllegalArgumentException("Folder item type exceeds maximum length");
            }
            if (!seen.add(item.id())) {
                throw new IllegalArgumentException(
                        "Duplicate folder item ID: " + item.id());
            }
        }
        return items;
    }

    String serializeItems(List<FolderItem> items) {
        try {
            return objectMapper.writeValueAsString(items);
        } catch (Exception e) {
            throw new IllegalStateException(
                    "Failed to serialize folder items: " + e.getMessage());
        }
    }

    private void validateJsonField(String json, String fieldName, int maxLength) {
        if (json.length() > maxLength) {
            throw new IllegalArgumentException(
                    "Folder " + fieldName + " exceeds maximum allowed size");
        }
        try {
            objectMapper.readTree(json);
        } catch (Exception e) {
            throw new IllegalArgumentException(
                    "Folder " + fieldName + " is not valid JSON");
        }
    }

    private static String sanitizeForLog(String value) {
        if (value == null) return null;
        return value.replace('\n', ' ').replace('\r', ' ');
    }

    static String escapeJson(String value) {
        if (value == null) return "";
        StringBuilder sb = new StringBuilder(value.length());
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            switch (c) {
                case '"' -> sb.append("\\\"");
                case '\\' -> sb.append("\\\\");
                case '\b' -> sb.append("\\b");
                case '\f' -> sb.append("\\f");
                case '\n' -> sb.append("\\n");
                case '\r' -> sb.append("\\r");
                case '\t' -> sb.append("\\t");
                default -> {
                    if (c < 0x20) {
                        sb.append(String.format(Locale.ROOT, "\\u%04x", (int) c));
                    } else {
                        sb.append(c);
                    }
                }
            }
        }
        return sb.toString();
    }
}
