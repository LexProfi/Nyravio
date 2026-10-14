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

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ai.evacortex.nyravio.error.ConflictException;
import ai.evacortex.nyravio.error.EntityNotFoundException;
import ai.evacortex.nyravio.identity.PasswordService;
import ai.evacortex.nyravio.identity.Role;
import ai.evacortex.nyravio.identity.User;
import ai.evacortex.nyravio.identity.UserRepository;
import ai.evacortex.nyravio.permission.GrantType;
import ai.evacortex.nyravio.permission.GranteeType;
import ai.evacortex.nyravio.permission.Permission;
import ai.evacortex.nyravio.permission.PermissionGrant;
import ai.evacortex.nyravio.permission.PermissionGrantRepository;
import ai.evacortex.nyravio.permission.PermissionService;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

@SpringBootTest
@ActiveProfiles("test")
class GroupServiceTest {

    @Autowired private GroupService groupService;
    @Autowired private GroupRepository groupRepository;
    @Autowired private GroupMemberRepository memberRepository;
    @Autowired private UserRepository userRepository;
    @Autowired private PermissionGrantRepository grantRepository;
    @Autowired private PermissionService permissionService;
    @Autowired private PasswordService passwordService;

    private static final String TENANT = "test-tenant";
    private User adminUser;
    private User regularUser;
    private User anotherUser;

    @BeforeEach
    void setUp() {
        adminUser = new User(TENANT, "admin@test.com", "Admin",
                passwordService.hash("password123A"), Role.ADMIN);
        userRepository.save(adminUser);

        regularUser = new User(TENANT, "user@test.com", "User",
                passwordService.hash("password123A"), Role.USER);
        userRepository.save(regularUser);

        anotherUser = new User(TENANT, "another@test.com", "Another",
                passwordService.hash("password123A"), Role.USER);
        userRepository.save(anotherUser);

        permissionService.invalidateAll();
    }

    @AfterEach
    void tearDown() {
        grantRepository.deleteAll();
        memberRepository.deleteAll();
        groupRepository.deleteAll();
        userRepository.deleteAll();
        permissionService.invalidateAll();
    }

    @Test
    void createGroupSucceeds() {
        Group group = groupService.createGroup(TENANT, "Engineering", "Dev team", adminUser.getId());

        assertThat(group.getId()).isNotNull();
        assertThat(group.getName()).isEqualTo("Engineering");
        assertThat(group.getDescription()).isEqualTo("Dev team");
        assertThat(group.getTenantId()).isEqualTo(TENANT);
        assertThat(group.getCreatedBy()).isEqualTo(adminUser.getId());
        assertThat(group.getCreatedAt()).isNotNull();
    }

    @Test
    void createGroupWithNullDescription() {
        Group group = groupService.createGroup(TENANT, "NoDesc", null, adminUser.getId());
        assertThat(group.getDescription()).isNull();
    }

    @Test
    void createGroupDuplicateNameThrowsConflict() {
        groupService.createGroup(TENANT, "Unique", null, adminUser.getId());

        assertThatThrownBy(() ->
                groupService.createGroup(TENANT, "Unique", null, adminUser.getId()))
                .isInstanceOf(ConflictException.class);
    }

    @Test
    void differentNamesInSameTenantAllowed() {
        Group first = groupService.createGroup(TENANT, "Alpha", null, adminUser.getId());
        Group second = groupService.createGroup(TENANT, "Beta", null, adminUser.getId());

        assertThat(first.getName()).isEqualTo("Alpha");
        assertThat(second.getName()).isEqualTo("Beta");
        assertThat(groupService.listGroups(TENANT)).hasSize(2);
    }

    @Test
    void getGroupSucceeds() {
        Group created = groupService.createGroup(TENANT, "FindMe", null, adminUser.getId());
        Group found = groupService.getGroup(created.getId(), TENANT);
        assertThat(found.getName()).isEqualTo("FindMe");
    }

    @Test
    void getGroupWrongTenantThrows() {
        Group created = groupService.createGroup(TENANT, "Hidden", null, adminUser.getId());

        assertThatThrownBy(() -> groupService.getGroup(created.getId(), "wrong-tenant"))
                .isInstanceOf(GroupNotFoundException.class);
    }

    @Test
    void getGroupNonexistentThrows() {
        assertThatThrownBy(() -> groupService.getGroup("nonexistent", TENANT))
                .isInstanceOf(GroupNotFoundException.class);
    }

    @Test
    void listGroupsReturnsTenantGroups() {
        groupService.createGroup(TENANT, "Group1", null, adminUser.getId());
        groupService.createGroup(TENANT, "Group2", null, adminUser.getId());

        List<Group> groups = groupService.listGroups(TENANT);
        assertThat(groups).hasSize(2);
    }

    @Test
    void listGroupsEmptyTenant() {
        List<Group> groups = groupService.listGroups("empty-tenant");
        assertThat(groups).isEmpty();
    }

    @Test
    void updateGroupName() {
        Group created = groupService.createGroup(TENANT, "Original", "Desc", adminUser.getId());
        Group updated = groupService.updateGroup(created.getId(), TENANT, "Renamed", "Desc", adminUser.getId());

        assertThat(updated.getName()).isEqualTo("Renamed");
        assertThat(updated.getDescription()).isEqualTo("Desc");
    }

    @Test
    void updateGroupDescription() {
        Group created = groupService.createGroup(TENANT, "Static", "Old", adminUser.getId());
        Group updated = groupService.updateGroup(created.getId(), TENANT, "Static", "New", adminUser.getId());

        assertThat(updated.getName()).isEqualTo("Static");
        assertThat(updated.getDescription()).isEqualTo("New");
    }

    @Test
    void updateGroupDuplicateNameThrowsConflict() {
        groupService.createGroup(TENANT, "Existing", null, adminUser.getId());
        Group second = groupService.createGroup(TENANT, "ToRename", null, adminUser.getId());

        assertThatThrownBy(() ->
                groupService.updateGroup(second.getId(), TENANT, "Existing", null, adminUser.getId()))
                .isInstanceOf(ConflictException.class);
    }

    @Test
    void updateGroupKeepSameNameAllowed() {
        Group created = groupService.createGroup(TENANT, "KeepName", null, adminUser.getId());
        Group updated = groupService.updateGroup(
                created.getId(), TENANT, "KeepName", "Added desc", adminUser.getId());
        assertThat(updated.getDescription()).isEqualTo("Added desc");
    }

    @Test
    void deleteGroupRemovesEntity() {
        Group created = groupService.createGroup(TENANT, "ToDelete", null, adminUser.getId());
        groupService.deleteGroup(created.getId(), TENANT, adminUser.getId());
        assertThat(groupRepository.findById(created.getId())).isEmpty();
    }

    @Test
    void deleteGroupCascadesPermissionGrants() {
        Group group = groupService.createGroup(TENANT, "WithGrants", null, adminUser.getId());
        grantRepository.save(new PermissionGrant(TENANT, GranteeType.GROUP,
                group.getId(), Permission.WRITE_MODELS, GrantType.GRANT));

        groupService.deleteGroup(group.getId(), TENANT, adminUser.getId());

        List<PermissionGrant> remaining = grantRepository
                .findAllByTenantIdAndGranteeTypeAndGranteeId(TENANT, GranteeType.GROUP, group.getId());
        assertThat(remaining).isEmpty();
    }

    @Test
    void addMemberSucceeds() {
        Group group = groupService.createGroup(TENANT, "Team", null, adminUser.getId());
        GroupMember member = groupService.addMember(
                group.getId(), TENANT, regularUser.getId(), adminUser.getId());

        assertThat(member.getGroupId()).isEqualTo(group.getId());
        assertThat(member.getUserId()).isEqualTo(regularUser.getId());
    }

    @Test
    void addDuplicateMemberThrowsConflict() {
        Group group = groupService.createGroup(TENANT, "Team", null, adminUser.getId());
        groupService.addMember(group.getId(), TENANT, regularUser.getId(), adminUser.getId());

        assertThatThrownBy(() ->
                groupService.addMember(group.getId(), TENANT, regularUser.getId(), adminUser.getId()))
                .isInstanceOf(ConflictException.class);
    }

    @Test
    void addMemberUserNotInTenantThrows() {
        Group group = groupService.createGroup(TENANT, "Team", null, adminUser.getId());

        assertThatThrownBy(() ->
                groupService.addMember(group.getId(), TENANT, "nonexistent", adminUser.getId()))
                .isInstanceOf(EntityNotFoundException.class);
    }

    @Test
    void removeMemberSucceeds() {
        Group group = groupService.createGroup(TENANT, "Team", null, adminUser.getId());
        groupService.addMember(group.getId(), TENANT, regularUser.getId(), adminUser.getId());

        groupService.removeMember(group.getId(), TENANT, regularUser.getId(), adminUser.getId());

        assertThat(memberRepository.findByGroupIdAndUserId(group.getId(), regularUser.getId()))
                .isEmpty();
    }

    @Test
    void removeMemberNotInGroupThrows() {
        Group group = groupService.createGroup(TENANT, "Team", null, adminUser.getId());

        assertThatThrownBy(() ->
                groupService.removeMember(group.getId(), TENANT, regularUser.getId(), adminUser.getId()))
                .isInstanceOf(EntityNotFoundException.class);
    }

    @Test
    void listMembersReturnsAll() {
        Group group = groupService.createGroup(TENANT, "Team", null, adminUser.getId());
        groupService.addMember(group.getId(), TENANT, regularUser.getId(), adminUser.getId());
        groupService.addMember(group.getId(), TENANT, anotherUser.getId(), adminUser.getId());

        List<GroupMember> members = groupService.listMembers(group.getId(), TENANT);
        assertThat(members).hasSize(2);
    }

    @Test
    void countMembersReflectsState() {
        Group group = groupService.createGroup(TENANT, "Team", null, adminUser.getId());
        assertThat(groupService.countMembers(group.getId())).isZero();

        groupService.addMember(group.getId(), TENANT, regularUser.getId(), adminUser.getId());
        assertThat(groupService.countMembers(group.getId())).isEqualTo(1);

        groupService.addMember(group.getId(), TENANT, anotherUser.getId(), adminUser.getId());
        assertThat(groupService.countMembers(group.getId())).isEqualTo(2);
    }

    @Test
    void addMemberInvalidatesPermissionCache() {
        Group group = groupService.createGroup(TENANT, "PermGroup", null, adminUser.getId());
        grantRepository.save(new PermissionGrant(TENANT, GranteeType.GROUP,
                group.getId(), Permission.WRITE_MODELS, GrantType.GRANT));

        Set<Permission> before = permissionService.getEffective(TENANT, regularUser.getId());
        assertThat(before).doesNotContain(Permission.WRITE_MODELS);

        groupService.addMember(group.getId(), TENANT, regularUser.getId(), adminUser.getId());

        Set<Permission> after = permissionService.getEffective(TENANT, regularUser.getId());
        assertThat(after).contains(Permission.WRITE_MODELS);
    }

    @Test
    void removeMemberInvalidatesPermissionCache() {
        Group group = groupService.createGroup(TENANT, "PermGroup", null, adminUser.getId());
        grantRepository.save(new PermissionGrant(TENANT, GranteeType.GROUP,
                group.getId(), Permission.WRITE_MODELS, GrantType.GRANT));
        groupService.addMember(group.getId(), TENANT, regularUser.getId(), adminUser.getId());

        Set<Permission> with = permissionService.getEffective(TENANT, regularUser.getId());
        assertThat(with).contains(Permission.WRITE_MODELS);

        groupService.removeMember(group.getId(), TENANT, regularUser.getId(), adminUser.getId());

        Set<Permission> without = permissionService.getEffective(TENANT, regularUser.getId());
        assertThat(without).doesNotContain(Permission.WRITE_MODELS);
    }

    @Test
    void deleteGroupInvalidatesMemberPermissionCaches() {
        Group group = groupService.createGroup(TENANT, "TempGroup", null, adminUser.getId());
        grantRepository.save(new PermissionGrant(TENANT, GranteeType.GROUP,
                group.getId(), Permission.MANAGE_INTEGRATIONS, GrantType.GRANT));
        groupService.addMember(group.getId(), TENANT, regularUser.getId(), adminUser.getId());

        Set<Permission> withGroup = permissionService.getEffective(TENANT, regularUser.getId());
        assertThat(withGroup).contains(Permission.MANAGE_INTEGRATIONS);

        groupService.deleteGroup(group.getId(), TENANT, adminUser.getId());

        Set<Permission> afterDelete = permissionService.getEffective(TENANT, regularUser.getId());
        assertThat(afterDelete).doesNotContain(Permission.MANAGE_INTEGRATIONS);
    }
}
