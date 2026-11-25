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
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Queue;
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
    private final AuditService auditService;
    private final FolderProperties properties;
    private final ObjectMapper objectMapper;

    public FolderService(FolderRepository folderRepository,
                         AuditService auditService,
                         FolderProperties properties,
                         ObjectMapper objectMapper) {
        this.folderRepository = folderRepository;
        this.auditService = auditService;
        this.properties = properties;
        this.objectMapper = objectMapper;
    }

    @Transactional
    public Folder createFolder(String tenantId, String ownerId,
                               String name, String parentFolderId, Integer position) {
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
        return requireFolder(id, tenantId, ownerId);
    }

    @Transactional(readOnly = true)
    public List<Folder> listFolders(String tenantId, String ownerId) {
        return folderRepository.findAllByTenantIdAndOwnerId(tenantId, ownerId);
    }

    @Transactional
    public Folder updateFolder(String id, String tenantId, String ownerId,
                               String name, String parentFolderId,
                               boolean moveToRoot,
                               Integer position, Boolean expanded,
                               String items, String data, String meta) {
        // When items are being modified, acquire pessimistic lock on all user
        // folders to prevent races with concurrent addItem/removeItem (FOLDER-01).
        Folder folder;
        if (items != null) {
            List<Folder> allFolders = folderRepository
                    .findAllByTenantIdAndOwnerIdForUpdate(tenantId, ownerId);
            folder = allFolders.stream()
                    .filter(f -> f.getId().equals(id) && f.getOwnerId().equals(ownerId))
                    .findFirst()
                    .orElseThrow(FolderNotFoundException::new);
        } else {
            folder = requireFolder(id, tenantId, ownerId);
        }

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
            // Deduplicate items to prevent duplicates from bypassing addItem
            // protocol (FOLDER-02).
            List<FolderItem> parsedItems = deduplicateItems(parseItems(items));
            if (parsedItems.size() > properties.maxItemsPerFolder()) {
                throw new FolderLimitExceededException(
                        "items per folder", properties.maxItemsPerFolder());
            }
            folder.setItems(serializeItems(parsedItems));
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
        // Acquire pessimistic write locks on ALL user folders to prevent
        // concurrent addItem calls from placing the same item in two folders.
        List<Folder> allFolders = folderRepository
                .findAllByTenantIdAndOwnerIdForUpdate(tenantId, ownerId);

        Folder folder = allFolders.stream()
                .filter(f -> f.getId().equals(folderId))
                .findFirst()
                .orElseThrow(FolderNotFoundException::new);

        List<FolderItem> currentItems = parseItems(folder.getItems());

        boolean alreadyPresent = currentItems.stream()
                .anyMatch(i -> i.type().equals(itemType) && i.id().equals(itemId));
        if (alreadyPresent) {
            return folder;
        }

        if (currentItems.size() >= properties.maxItemsPerFolder()) {
            throw new FolderLimitExceededException(
                    "items per folder", properties.maxItemsPerFolder());
        }

        // Remove item from any other folder. An item can only exist in one
        // folder at a time, so break after the first match.
        for (Folder other : allFolders) {
            if (other.getId().equals(folderId)) {
                continue;
            }
            List<FolderItem> otherItems = parseItems(other.getItems());
            boolean removed = otherItems.removeIf(
                    i -> i.type().equals(itemType) && i.id().equals(itemId));
            if (removed) {
                other.setItems(serializeItems(otherItems));
                folderRepository.save(other);
                break;
            }
        }

        currentItems.add(new FolderItem(itemType, itemId));
        folder.setItems(serializeItems(currentItems));
        folderRepository.save(folder);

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
        // Acquire pessimistic lock to prevent races with concurrent addItem
        // that might be moving the same item between folders (FOLDER-01).
        List<Folder> allFolders = folderRepository
                .findAllByTenantIdAndOwnerIdForUpdate(tenantId, ownerId);
        Folder folder = allFolders.stream()
                .filter(f -> f.getId().equals(folderId) && f.getOwnerId().equals(ownerId))
                .findFirst()
                .orElseThrow(FolderNotFoundException::new);
        List<FolderItem> currentItems = parseItems(folder.getItems());

        boolean removed = currentItems.removeIf(
                i -> i.type().equals(itemType) && i.id().equals(itemId));
        if (removed) {
            folder.setItems(serializeItems(currentItems));
            folderRepository.save(folder);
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

    List<FolderItem> parseItems(String itemsJson) {
        if (itemsJson == null || itemsJson.isBlank()) {
            return new ArrayList<>();
        }
        try {
            return new ArrayList<>(objectMapper.readValue(itemsJson, ITEM_LIST_TYPE));
        } catch (Exception e) {
            log.warn("Failed to parse folder items JSON, returning empty list: {}",
                    e.getMessage());
            return new ArrayList<>();
        }
    }

    String serializeItems(List<FolderItem> items) {
        try {
            return objectMapper.writeValueAsString(items);
        } catch (Exception e) {
            log.warn("Failed to serialize folder items: {}", e.getMessage());
            return "[]";
        }
    }

    private List<FolderItem> deduplicateItems(List<FolderItem> items) {
        var seen = new java.util.LinkedHashSet<String>();
        List<FolderItem> deduped = new ArrayList<>();
        for (FolderItem item : items) {
            String key = item.type() + ":" + item.id();
            if (seen.add(key)) {
                deduped.add(item);
            }
        }
        return deduped;
    }

    private void validateItemCount(String itemsJson) {
        List<FolderItem> items = parseItems(itemsJson);
        if (items.size() > properties.maxItemsPerFolder()) {
            throw new FolderLimitExceededException(
                    "items per folder", properties.maxItemsPerFolder());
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
