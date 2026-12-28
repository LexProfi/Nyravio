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
package ai.evacortex.nyravio.group;

import ai.evacortex.nyravio.audit.AuditAction;
import ai.evacortex.nyravio.audit.AuditEntry;
import ai.evacortex.nyravio.audit.AuditResourceType;
import ai.evacortex.nyravio.audit.AuditService;
import ai.evacortex.nyravio.error.ConflictException;
import ai.evacortex.nyravio.error.EntityNotFoundException;
import ai.evacortex.nyravio.identity.UserRepository;
import ai.evacortex.nyravio.permission.GranteeType;
import ai.evacortex.nyravio.permission.PermissionAdminService;
import ai.evacortex.nyravio.permission.PermissionService;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

@Service
public class GroupService {

    private static final Logger log = LoggerFactory.getLogger(GroupService.class);

    private final GroupRepository groupRepository;
    private final GroupMemberRepository memberRepository;
    private final UserRepository userRepository;
    private final PermissionAdminService permissionAdminService;
    private final PermissionService permissionService;
    private final AuditService auditService;

    public GroupService(GroupRepository groupRepository,
                        GroupMemberRepository memberRepository,
                        UserRepository userRepository,
                        PermissionAdminService permissionAdminService,
                        PermissionService permissionService,
                        AuditService auditService) {
        this.groupRepository = groupRepository;
        this.memberRepository = memberRepository;
        this.userRepository = userRepository;
        this.permissionAdminService = permissionAdminService;
        this.permissionService = permissionService;
        this.auditService = auditService;
    }

    @Transactional
    public Group createGroup(String tenantId, String name, String description, String creatorId) {
        if (groupRepository.existsByTenantIdAndName(tenantId, name)) {
            throw new ConflictException("Group name already exists for this tenant");
        }

        Group group = new Group(tenantId, name, description, creatorId);
        Group saved;
        try {
            saved = groupRepository.save(group);
        } catch (DataIntegrityViolationException e) {
            throw new ConflictException("Group name already exists for this tenant");
        }

        auditService.record(AuditEntry.builder(tenantId, AuditAction.CREATED,
                        AuditResourceType.GROUP)
                .actorId(creatorId)
                .resourceId(saved.getId())
                .details("{\"name\":\"" + escapeJson(name) + "\"}")
                .build());

        log.info("Group created (id={}, name={}, tenant={})", saved.getId(),
                sanitizeForLog(name), tenantId);
        return saved;
    }

    public Group getGroup(String id, String tenantId) {
        return groupRepository.findByIdAndTenantId(id, tenantId)
                .orElseThrow(GroupNotFoundException::new);
    }

    public List<Group> listGroups(String tenantId) {
        return groupRepository.findAllByTenantId(tenantId, PageRequest.of(0, 500));
    }

    @Transactional
    public Group updateGroup(String id, String tenantId, String name,
                              String description, String actorId) {
        Group group = groupRepository.findByIdAndTenantId(id, tenantId)
                .orElseThrow(GroupNotFoundException::new);

        if (!name.equals(group.getName())
                && groupRepository.existsByTenantIdAndName(tenantId, name)) {
            throw new ConflictException("Group name already exists for this tenant");
        }

        group.setName(name);
        group.setDescription(description);
        Group saved;
        try {
            saved = groupRepository.save(group);
        } catch (DataIntegrityViolationException e) {
            throw new ConflictException("Group name already exists for this tenant");
        }

        auditService.record(AuditEntry.builder(tenantId, AuditAction.UPDATED,
                        AuditResourceType.GROUP)
                .actorId(actorId)
                .resourceId(id)
                .build());

        log.info("Group updated (id={}, tenant={})", id, tenantId);
        return saved;
    }

    @Transactional
    public void deleteGroup(String id, String tenantId, String actorId) {
        Group group = groupRepository.findByIdAndTenantId(id, tenantId)
                .orElseThrow(GroupNotFoundException::new);

        List<String> memberUserIds = memberRepository.findAllUserIdsByGroupId(id);
        permissionAdminService.deleteGrantsForGrantee(tenantId, GranteeType.GROUP, id);
        memberRepository.deleteAllByGroupId(id);
        groupRepository.delete(group);

        scheduleAfterCommit(() -> {
            for (String userId : memberUserIds) {
                permissionService.invalidate(tenantId, userId);
            }
        });

        auditService.record(AuditEntry.builder(tenantId, AuditAction.DELETED,
                        AuditResourceType.GROUP)
                .actorId(actorId)
                .resourceId(id)
                .details("{\"name\":\"" + escapeJson(group.getName()) + "\"}")
                .build());

        log.info("Group deleted (id={}, name={}, tenant={})", id,
                sanitizeForLog(group.getName()), tenantId);
    }

    @Transactional
    public GroupMember addMember(String groupId, String tenantId,
                                 String userId, String actorId) {
        Group group = groupRepository.findByIdAndTenantId(groupId, tenantId)
                .orElseThrow(GroupNotFoundException::new);

        if (!userRepository.findById(userId)
                .filter(u -> u.getTenantId().equals(tenantId))
                .isPresent()) {
            throw new EntityNotFoundException("User", userId);
        }

        if (memberRepository.existsByGroupIdAndUserId(groupId, userId)) {
            throw new ConflictException("User is already a member of this group");
        }

        GroupMember member = new GroupMember(groupId, userId);
        GroupMember saved;
        try {
            saved = memberRepository.save(member);
        } catch (DataIntegrityViolationException e) {
            throw new ConflictException("User is already a member of this group");
        }
        scheduleAfterCommit(() -> permissionService.invalidate(tenantId, userId));

        auditService.record(AuditEntry.builder(tenantId, AuditAction.ASSIGNED,
                        AuditResourceType.GROUP)
                .actorId(actorId)
                .resourceId(groupId)
                .details("{\"userId\":\"" + escapeJson(userId) + "\",\"groupName\":\"" + escapeJson(group.getName()) + "\"}")
                .build());

        log.info("Member added to group (groupId={}, userId={}, tenant={})",
                groupId, userId, tenantId);
        return saved;
    }

    @Transactional
    public void removeMember(String groupId, String tenantId,
                              String userId, String actorId) {
        groupRepository.findByIdAndTenantId(groupId, tenantId)
                .orElseThrow(GroupNotFoundException::new);

        GroupMember member = memberRepository.findByGroupIdAndUserId(groupId, userId)
                .orElseThrow(() -> new EntityNotFoundException("Member", userId));

        memberRepository.delete(member);
        scheduleAfterCommit(() -> permissionService.invalidate(tenantId, userId));

        auditService.record(AuditEntry.builder(tenantId, AuditAction.REVOKED,
                        AuditResourceType.GROUP)
                .actorId(actorId)
                .resourceId(groupId)
                .details("{\"userId\":\"" + escapeJson(userId) + "\"}")
                .build());

        log.info("Member removed from group (groupId={}, userId={}, tenant={})",
                groupId, userId, tenantId);
    }

    public List<GroupMemberResponse> directory(String groupId, String tenantId) {
        var members = listMembers(groupId, tenantId);
        var names = new java.util.HashMap<String, String>();
        userRepository.findAllById(members.stream().map(GroupMember::getUserId).toList()).stream()
                .filter(user -> tenantId.equals(user.getTenantId()))
                .forEach(user -> names.put(user.getId(), user.getDisplayName()));
        return members.stream().map(member -> GroupMemberResponse.from(member, names.get(member.getUserId()))).toList();
    }

    public List<GroupMember> listMembers(String groupId, String tenantId) {
        groupRepository.findByIdAndTenantId(groupId, tenantId)
                .orElseThrow(GroupNotFoundException::new);
        return memberRepository.findAllByGroupId(groupId, PageRequest.of(0, 10_000));
    }

    public int countMembers(String groupId) {
        return (int) memberRepository.countByGroupId(groupId);
    }

    private void scheduleAfterCommit(Runnable action) {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(
                    new TransactionSynchronization() {
                        @Override
                        public void afterCommit() {
                            action.run();
                        }
                    });
        } else {
            action.run();
        }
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
