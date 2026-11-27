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

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ai.evacortex.nyravio.audit.AuditService;
import ai.evacortex.nyravio.common.AdvisoryLockService;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import static org.mockito.ArgumentMatchers.eq;
import tools.jackson.databind.ObjectMapper;

@ExtendWith(MockitoExtension.class)
class FolderServiceTest {

    @Mock private FolderRepository folderRepository;
    @Mock private FolderMemberRepository memberRepository;
    @Mock private AuditService auditService;
    @Mock private AdvisoryLockService advisoryLockService;

    private FolderService service;
    private final ObjectMapper objectMapper = new ObjectMapper();

    private static final String TENANT = "t1";
    private static final String OWNER = "owner-1";
    private static final String OTHER_USER = "other-1";

    @BeforeEach
    void setUp() {
        FolderProperties props = new FolderProperties(5, 200, 500);
        service = new FolderService(
                folderRepository, memberRepository, auditService,
                advisoryLockService, props, objectMapper);
    }

    private Folder makeFolder(String name) {
        return new Folder(TENANT, OWNER, name);
    }

    private Folder makeFolderWithParent(String name, String parentId) {
        Folder f = new Folder(TENANT, OWNER, name);
        f.setParentFolderId(parentId);
        return f;
    }

    private void stubFolderLookup(Folder folder) {
        when(folderRepository.findByIdAndTenantId(folder.getId(), TENANT))
                .thenReturn(Optional.of(folder));
    }

    @Nested
    class ValidateJsonField {

        @Test
        void rejectsInvalidJsonInDataField() {
            Folder folder = makeFolder("Test");
            stubFolderLookup(folder);

            assertThatThrownBy(() -> service.updateFolder(
                    folder.getId(), TENANT, OWNER,
                    null, null, false, null, null,
                    null, "not json", null))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("not valid JSON");
        }

        @Test
        void rejectsInvalidJsonInMetaField() {
            Folder folder = makeFolder("Test");
            stubFolderLookup(folder);

            assertThatThrownBy(() -> service.updateFolder(
                    folder.getId(), TENANT, OWNER,
                    null, null, false, null, null,
                    null, null, "{{bad"))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("not valid JSON");
        }

        @Test
        void rejectsInvalidJsonInItemsField() {
            Folder folder = makeFolder("Test");
            stubFolderLookup(folder);

            assertThatThrownBy(() -> service.updateFolder(
                    folder.getId(), TENANT, OWNER,
                    null, null, false, null, null,
                    "broken json", null, null))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("not valid JSON");
        }

        @Test
        void rejectsOversizedDataField() {
            Folder folder = makeFolder("Test");
            stubFolderLookup(folder);
            String oversized = "{\"x\":\"" + "a".repeat(65536) + "\"}";

            assertThatThrownBy(() -> service.updateFolder(
                    folder.getId(), TENANT, OWNER,
                    null, null, false, null, null,
                    null, oversized, null))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("exceeds maximum");
        }

        @Test
        void rejectsOversizedMetaField() {
            Folder folder = makeFolder("Test");
            stubFolderLookup(folder);
            String oversized = "{\"x\":\"" + "a".repeat(16384) + "\"}";

            assertThatThrownBy(() -> service.updateFolder(
                    folder.getId(), TENANT, OWNER,
                    null, null, false, null, null,
                    null, null, oversized))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("exceeds maximum");
        }

        @Test
        void rejectsOversizedItemsField() {
            Folder folder = makeFolder("Test");
            stubFolderLookup(folder);
            String oversized = "[" + "\"a\",".repeat(16400) + "\"a\"]";

            assertThatThrownBy(() -> service.updateFolder(
                    folder.getId(), TENANT, OWNER,
                    null, null, false, null, null,
                    oversized, null, null))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("exceeds maximum");
        }

        @Test
        void acceptsValidJsonInDataField() {
            Folder folder = makeFolder("Test");
            stubFolderLookup(folder);
            when(folderRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));

            Folder result = service.updateFolder(
                    folder.getId(), TENANT, OWNER,
                    null, null, false, null, null,
                    null, "{\"key\":\"value\"}", null);

            assertThat(result.getData()).isEqualTo("{\"key\":\"value\"}");
        }
    }

    @Nested
    class CreateFolder {

        @Test
        void createsRootFolder() {
            when(folderRepository.countByTenantIdAndOwnerId(TENANT, OWNER)).thenReturn(0L);
            when(folderRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));

            Folder result = service.createFolder(TENANT, OWNER, "Work", null, null);

            assertThat(result.getName()).isEqualTo("Work");
            assertThat(result.getParentFolderId()).isNull();
            assertThat(result.getTenantId()).isEqualTo(TENANT);
            assertThat(result.getOwnerId()).isEqualTo(OWNER);
            verify(folderRepository).save(any());
            verify(auditService).record(any());
        }

        @Test
        void createsChildFolder() {
            Folder parent = makeFolder("Parent");
            when(folderRepository.countByTenantIdAndOwnerId(TENANT, OWNER)).thenReturn(1L);
            when(folderRepository.findAllByTenantIdAndOwnerId(TENANT, OWNER))
                    .thenReturn(List.of(parent));
            when(folderRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));

            Folder result = service.createFolder(
                    TENANT, OWNER, "Child", parent.getId(), null);

            assertThat(result.getParentFolderId()).isEqualTo(parent.getId());
        }

        @Test
        void setsPositionWhenProvided() {
            when(folderRepository.countByTenantIdAndOwnerId(TENANT, OWNER)).thenReturn(0L);
            when(folderRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));

            Folder result = service.createFolder(TENANT, OWNER, "Folder", null, 5);

            assertThat(result.getPosition()).isEqualTo(5);
        }

        @Test
        void rejectsFolderCountExceedingCap() {
            when(folderRepository.countByTenantIdAndOwnerId(TENANT, OWNER)).thenReturn(200L);

            assertThatThrownBy(() ->
                    service.createFolder(TENANT, OWNER, "Too many", null, null))
                    .isInstanceOf(FolderLimitExceededException.class);
        }

        @Test
        void rejectsParentNotFound() {
            when(folderRepository.countByTenantIdAndOwnerId(TENANT, OWNER)).thenReturn(0L);
            when(folderRepository.findAllByTenantIdAndOwnerId(TENANT, OWNER))
                    .thenReturn(List.of());

            assertThatThrownBy(() ->
                    service.createFolder(TENANT, OWNER, "Child", "missing", null))
                    .isInstanceOf(FolderNotFoundException.class);
        }

        @Test
        void rejectsDepthExceeded() {
            Folder root = makeFolder("L1");
            Folder l2 = makeFolderWithParent("L2", root.getId());
            Folder l3 = makeFolderWithParent("L3", l2.getId());
            Folder l4 = makeFolderWithParent("L4", l3.getId());
            Folder l5 = makeFolderWithParent("L5", l4.getId());

            when(folderRepository.countByTenantIdAndOwnerId(TENANT, OWNER)).thenReturn(5L);
            when(folderRepository.findAllByTenantIdAndOwnerId(TENANT, OWNER))
                    .thenReturn(List.of(root, l2, l3, l4, l5));

            assertThatThrownBy(() ->
                    service.createFolder(TENANT, OWNER, "L6", l5.getId(), null))
                    .isInstanceOf(FolderDepthExceededException.class);
        }

        @Test
        void blankParentIdTreatedAsNull() {
            when(folderRepository.countByTenantIdAndOwnerId(TENANT, OWNER)).thenReturn(0L);
            when(folderRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));

            Folder result = service.createFolder(TENANT, OWNER, "Root", "  ", null);

            assertThat(result.getParentFolderId()).isNull();
        }
    }

    @Nested
    class GetFolder {

        @Test
        void returnsOwnedFolder() {
            Folder folder = makeFolder("Test");
            when(folderRepository.findByIdAndTenantId(folder.getId(), TENANT))
                    .thenReturn(Optional.of(folder));

            Folder result = service.getFolder(folder.getId(), TENANT, OWNER);

            assertThat(result.getId()).isEqualTo(folder.getId());
        }

        @Test
        void throwsNotFoundForMissing() {
            when(folderRepository.findByIdAndTenantId("missing", TENANT))
                    .thenReturn(Optional.empty());

            assertThatThrownBy(() -> service.getFolder("missing", TENANT, OWNER))
                    .isInstanceOf(FolderNotFoundException.class);
        }

        @Test
        void throwsNotFoundForNonOwned() {
            Folder folder = makeFolder("Test");
            when(folderRepository.findByIdAndTenantId(folder.getId(), TENANT))
                    .thenReturn(Optional.of(folder));

            assertThatThrownBy(() ->
                    service.getFolder(folder.getId(), TENANT, OTHER_USER))
                    .isInstanceOf(FolderNotFoundException.class);
        }
    }

    @Nested
    class ListFolders {

        @Test
        void delegatesToRepository() {
            Folder f1 = makeFolder("A");
            Folder f2 = makeFolder("B");
            when(folderRepository.findAllByTenantIdAndOwnerId(TENANT, OWNER))
                    .thenReturn(List.of(f1, f2));

            List<Folder> result = service.listFolders(TENANT, OWNER);

            assertThat(result).hasSize(2);
        }
    }

    @Nested
    class UpdateFolder {

        @Test
        void renamesFolder() {
            Folder folder = makeFolder("Old");
            when(folderRepository.findByIdAndTenantId(folder.getId(), TENANT))
                    .thenReturn(Optional.of(folder));
            when(folderRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));

            Folder result = service.updateFolder(folder.getId(), TENANT, OWNER,
                    "New", null, false, null, null, null, null, null);

            assertThat(result.getName()).isEqualTo("New");
            verify(auditService).record(any());
        }

        @Test
        void blankNamePreservesExisting() {
            Folder folder = makeFolder("Keep");
            when(folderRepository.findByIdAndTenantId(folder.getId(), TENANT))
                    .thenReturn(Optional.of(folder));
            when(folderRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));

            Folder result = service.updateFolder(folder.getId(), TENANT, OWNER,
                    "  ", null, false, null, null, null, null, null);

            assertThat(result.getName()).isEqualTo("Keep");
        }

        @Test
        void movesToNewParent() {
            Folder parent = makeFolder("Parent");
            Folder child = makeFolder("Child");
            when(folderRepository.findByIdAndTenantId(child.getId(), TENANT))
                    .thenReturn(Optional.of(child));
            when(folderRepository.findAllByTenantIdAndOwnerId(TENANT, OWNER))
                    .thenReturn(List.of(parent, child));
            when(folderRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));

            Folder result = service.updateFolder(child.getId(), TENANT, OWNER,
                    null, parent.getId(), false, null, null, null, null, null);

            assertThat(result.getParentFolderId()).isEqualTo(parent.getId());
        }

        @Test
        void movesToRoot() {
            Folder parent = makeFolder("Parent");
            Folder child = makeFolderWithParent("Child", parent.getId());
            when(folderRepository.findByIdAndTenantId(child.getId(), TENANT))
                    .thenReturn(Optional.of(child));
            when(folderRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));

            Folder result = service.updateFolder(child.getId(), TENANT, OWNER,
                    null, null, true, null, null, null, null, null);

            assertThat(result.getParentFolderId()).isNull();
        }

        @Test
        void updatesPositionAndExpanded() {
            Folder folder = makeFolder("Folder");
            when(folderRepository.findByIdAndTenantId(folder.getId(), TENANT))
                    .thenReturn(Optional.of(folder));
            when(folderRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));

            Folder result = service.updateFolder(folder.getId(), TENANT, OWNER,
                    null, null, false, 10, false, null, null, null);

            assertThat(result.getPosition()).isEqualTo(10);
            assertThat(result.isExpanded()).isFalse();
        }

        @Test
        void updatesItemsJson() {
            Folder folder = makeFolder("Folder");
            stubFolderLookup(folder);
            when(folderRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));
            when(memberRepository.save(any(FolderMember.class)))
                    .thenAnswer(inv -> inv.getArgument(0));
            // First call returns empty (no existing members) during sync.
            // Second call returns the saved member during serialization.
            FolderMember member = new FolderMember(
                    folder.getId(), "c1", "conversation", TENANT, OWNER);
            when(memberRepository.findAllByFolderIdOrderByPositionAscAddedAtAsc(folder.getId()))
                    .thenReturn(List.of())
                    .thenReturn(List.of(member));

            String items = "[{\"type\":\"conversation\",\"id\":\"c1\"}]";
            Folder result = service.updateFolder(folder.getId(), TENANT, OWNER,
                    null, null, false, null, null, items, null, null);

            verify(memberRepository).deleteByItemIdAndTenantIdAndOwnerIdAndItemType(
                    "c1", TENANT, OWNER, "conversation");
            verify(memberRepository).save(any(FolderMember.class));
            assertThat(result.getItems()).contains("c1");
        }

        @Test
        void updatesDataAndMeta() {
            Folder folder = makeFolder("Folder");
            when(folderRepository.findByIdAndTenantId(folder.getId(), TENANT))
                    .thenReturn(Optional.of(folder));
            when(folderRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));

            Folder result = service.updateFolder(folder.getId(), TENANT, OWNER,
                    null, null, false, null, null, null, "{\"color\":\"blue\"}", "{\"v\":1}");

            assertThat(result.getData()).isEqualTo("{\"color\":\"blue\"}");
            assertThat(result.getMeta()).isEqualTo("{\"v\":1}");
        }

        @Test
        void rejectsCycleOnMove() {
            Folder parent = makeFolder("Parent");
            Folder child = makeFolderWithParent("Child", parent.getId());
            when(folderRepository.findByIdAndTenantId(parent.getId(), TENANT))
                    .thenReturn(Optional.of(parent));
            when(folderRepository.findAllByTenantIdAndOwnerId(TENANT, OWNER))
                    .thenReturn(List.of(parent, child));

            assertThatThrownBy(() -> service.updateFolder(parent.getId(), TENANT, OWNER,
                    null, child.getId(), false, null, null, null, null, null))
                    .isInstanceOf(FolderCycleDetectedException.class);
        }

        @Test
        void rejectsDepthExceededOnMove() {
            Folder root = makeFolder("L1");
            Folder l2 = makeFolderWithParent("L2", root.getId());
            Folder l3 = makeFolderWithParent("L3", l2.getId());
            Folder l4 = makeFolderWithParent("L4", l3.getId());
            Folder deepTree = makeFolder("DeepRoot");
            Folder deepChild = makeFolderWithParent("DeepChild", deepTree.getId());

            when(folderRepository.findByIdAndTenantId(deepTree.getId(), TENANT))
                    .thenReturn(Optional.of(deepTree));
            when(folderRepository.findAllByTenantIdAndOwnerId(TENANT, OWNER))
                    .thenReturn(List.of(root, l2, l3, l4, deepTree, deepChild));

            assertThatThrownBy(() -> service.updateFolder(
                    deepTree.getId(), TENANT, OWNER,
                    null, l4.getId(), false, null, null, null, null, null))
                    .isInstanceOf(FolderDepthExceededException.class);
        }

        @Test
        void rejectsItemCountExceedingCap() {
            Folder folder = makeFolder("Folder");
            stubFolderLookup(folder);

            StringBuilder sb = new StringBuilder("[");
            for (int i = 0; i < 501; i++) {
                if (i > 0) sb.append(",");
                sb.append("{\"type\":\"conversation\",\"id\":\"c").append(i).append("\"}");
            }
            sb.append("]");

            String tooMany = sb.toString();
            assertThatThrownBy(() -> service.updateFolder(folder.getId(), TENANT, OWNER,
                    null, null, false, null, null, tooMany, null, null))
                    .isInstanceOf(FolderLimitExceededException.class);
        }
    }

    @Nested
    class DeleteFolder {

        @Test
        void deletesAndAuditsSubtree() {
            Folder parent = makeFolder("Parent");
            Folder child = makeFolderWithParent("Child", parent.getId());
            when(folderRepository.findByIdAndTenantId(parent.getId(), TENANT))
                    .thenReturn(Optional.of(parent));
            when(folderRepository.findAllByTenantIdAndOwnerId(TENANT, OWNER))
                    .thenReturn(List.of(parent, child));

            service.deleteFolder(parent.getId(), TENANT, OWNER);

            verify(folderRepository).delete(parent);
            ArgumentCaptor<ai.evacortex.nyravio.audit.AuditEntry> captor =
                    ArgumentCaptor.forClass(ai.evacortex.nyravio.audit.AuditEntry.class);
            verify(auditService, org.mockito.Mockito.times(2)).record(captor.capture());
            List<String> auditedIds = captor.getAllValues().stream()
                    .map(ai.evacortex.nyravio.audit.AuditEntry::getResourceId).toList();
            assertThat(auditedIds).contains(parent.getId(), child.getId());
        }

        @Test
        void throwsNotFoundForMissing() {
            when(folderRepository.findByIdAndTenantId("missing", TENANT))
                    .thenReturn(Optional.empty());

            assertThatThrownBy(() -> service.deleteFolder("missing", TENANT, OWNER))
                    .isInstanceOf(FolderNotFoundException.class);
        }

        @Test
        void throwsNotFoundForNonOwned() {
            Folder folder = makeFolder("Test");
            when(folderRepository.findByIdAndTenantId(folder.getId(), TENANT))
                    .thenReturn(Optional.of(folder));

            assertThatThrownBy(() ->
                    service.deleteFolder(folder.getId(), TENANT, OTHER_USER))
                    .isInstanceOf(FolderNotFoundException.class);
            verify(folderRepository, never()).delete(any());
        }
    }

    @Nested
    class AddItem {

        @Test
        void addsItemToFolder() {
            Folder folder = makeFolder("Work");
            stubFolderLookup(folder);
            when(memberRepository.findByItemIdAndTenantIdAndOwnerId("c1", TENANT, OWNER))
                    .thenReturn(Optional.empty());
            when(memberRepository.findByFolderIdAndItemId(folder.getId(), "c1"))
                    .thenReturn(Optional.empty());
            when(memberRepository.countByFolderId(folder.getId())).thenReturn(0L);
            when(memberRepository.save(any(FolderMember.class)))
                    .thenAnswer(inv -> inv.getArgument(0));
            FolderMember saved = new FolderMember(
                    folder.getId(), "c1", "conversation", TENANT, OWNER);
            when(memberRepository.findAllByFolderIdOrderByPositionAscAddedAtAsc(folder.getId()))
                    .thenReturn(List.of(saved));

            Folder result = service.addItem(
                    folder.getId(), TENANT, OWNER, "conversation", "c1");

            verify(memberRepository).deleteByItemIdAndTenantIdAndOwnerIdAndItemType(
                    "c1", TENANT, OWNER, "conversation");
            verify(memberRepository).save(any(FolderMember.class));
            assertThat(result.getItems()).contains("c1");
        }

        @Test
        void silentlyMovesFromOtherFolder() {
            Folder target = makeFolder("Target");
            stubFolderLookup(target);
            FolderMember existingInOther = new FolderMember(
                    "other-folder-id", "c1", "conversation", TENANT, OWNER);
            when(memberRepository.findByItemIdAndTenantIdAndOwnerId("c1", TENANT, OWNER))
                    .thenReturn(Optional.of(existingInOther));
            when(memberRepository.findByFolderIdAndItemId(target.getId(), "c1"))
                    .thenReturn(Optional.empty());
            when(memberRepository.countByFolderId(target.getId())).thenReturn(0L);
            when(memberRepository.deleteByItemIdAndTenantIdAndOwnerIdAndItemType(
                    "c1", TENANT, OWNER, "conversation")).thenReturn(1);
            when(memberRepository.save(any(FolderMember.class)))
                    .thenAnswer(inv -> inv.getArgument(0));
            when(memberRepository.findAllByFolderIdOrderByPositionAscAddedAtAsc(target.getId()))
                    .thenReturn(List.of());

            service.addItem(target.getId(), TENANT, OWNER, "conversation", "c1");

            verify(memberRepository).deleteByItemIdAndTenantIdAndOwnerIdAndItemType(
                    "c1", TENANT, OWNER, "conversation");
            verify(memberRepository).save(any(FolderMember.class));
        }

        @Test
        void noOpWhenItemAlreadyPresent() {
            Folder folder = makeFolder("Work");
            stubFolderLookup(folder);
            FolderMember existing = new FolderMember(
                    folder.getId(), "c1", "conversation", TENANT, OWNER);
            when(memberRepository.findByFolderIdAndItemId(folder.getId(), "c1"))
                    .thenReturn(Optional.of(existing));
            when(memberRepository.findAllByFolderIdOrderByPositionAscAddedAtAsc(folder.getId()))
                    .thenReturn(List.of(existing));

            Folder result = service.addItem(
                    folder.getId(), TENANT, OWNER, "conversation", "c1");

            assertThat(result).isSameAs(folder);
            verify(memberRepository, never()).save(any());
        }

        @Test
        void rejectsItemCountExceedingCap() {
            FolderProperties smallCap = new FolderProperties(5, 200, 2);
            FolderService smallService = new FolderService(
                    folderRepository, memberRepository, auditService,
                    advisoryLockService, smallCap, objectMapper);

            Folder folder = makeFolder("Work");
            stubFolderLookup(folder);
            when(memberRepository.findByFolderIdAndItemId(folder.getId(), "c3"))
                    .thenReturn(Optional.empty());
            when(memberRepository.countByFolderId(folder.getId())).thenReturn(2L);

            assertThatThrownBy(() -> smallService.addItem(
                    folder.getId(), TENANT, OWNER, "conversation", "c3"))
                    .isInstanceOf(FolderLimitExceededException.class);
        }

        @Test
        void throwsNotFoundForMissingFolder() {
            when(folderRepository.findByIdAndTenantId("missing", TENANT))
                    .thenReturn(Optional.empty());

            assertThatThrownBy(() ->
                    service.addItem("missing", TENANT, OWNER, "conversation", "c1"))
                    .isInstanceOf(FolderNotFoundException.class);
        }
    }

    @Nested
    class RemoveItem {

        @Test
        void removesExistingItem() {
            Folder folder = makeFolder("Work");
            stubFolderLookup(folder);
            when(memberRepository.deleteByFolderIdAndItemIdAndItemType(
                    folder.getId(), "c1", "conversation")).thenReturn(1);
            FolderMember remaining = new FolderMember(
                    folder.getId(), "f1", "file", TENANT, OWNER);
            when(memberRepository.findAllByFolderIdOrderByPositionAscAddedAtAsc(folder.getId()))
                    .thenReturn(List.of(remaining));

            service.removeItem(folder.getId(), TENANT, OWNER, "conversation", "c1");

            verify(memberRepository).deleteByFolderIdAndItemIdAndItemType(
                    folder.getId(), "c1", "conversation");
            assertThat(folder.getItems()).doesNotContain("c1");
            assertThat(folder.getItems()).contains("f1");
            verify(auditService).record(any());
        }

        @Test
        void noOpWhenItemNotPresent() {
            Folder folder = makeFolder("Work");
            stubFolderLookup(folder);
            when(memberRepository.deleteByFolderIdAndItemIdAndItemType(
                    folder.getId(), "c99", "conversation")).thenReturn(0);

            service.removeItem(folder.getId(), TENANT, OWNER, "conversation", "c99");

            verify(auditService, never()).record(any());
        }

        @Test
        void throwsNotFoundForMissingFolder() {
            when(folderRepository.findByIdAndTenantId("missing", TENANT))
                    .thenReturn(Optional.empty());

            assertThatThrownBy(() ->
                    service.removeItem("missing", TENANT, OWNER, "conversation", "c1"))
                    .isInstanceOf(FolderNotFoundException.class);
        }
    }

    @Nested
    class TreeAlgorithms {

        @Test
        void calculateDepthAtRoot() {
            Folder root = makeFolder("Root");
            Map<String, Folder> index = Map.of(root.getId(), root);

            assertThat(FolderService.calculateDepth(root.getId(), index)).isEqualTo(1);
        }

        @Test
        void calculateDepthAtLevel3() {
            Folder l1 = makeFolder("L1");
            Folder l2 = makeFolderWithParent("L2", l1.getId());
            Folder l3 = makeFolderWithParent("L3", l2.getId());
            Map<String, Folder> index = Map.of(
                    l1.getId(), l1, l2.getId(), l2, l3.getId(), l3);

            assertThat(FolderService.calculateDepth(l3.getId(), index)).isEqualTo(3);
        }

        @Test
        void detectCycleDirectSelfReference() {
            Folder f = makeFolder("Self");
            Map<String, Folder> index = Map.of(f.getId(), f);

            assertThatThrownBy(() ->
                    FolderService.detectCycle(f.getId(), f.getId(), index))
                    .isInstanceOf(FolderCycleDetectedException.class);
        }

        @Test
        void detectCycleIndirect() {
            Folder a = makeFolder("A");
            Folder b = makeFolderWithParent("B", a.getId());
            Folder c = makeFolderWithParent("C", b.getId());
            Map<String, Folder> index = Map.of(
                    a.getId(), a, b.getId(), b, c.getId(), c);

            assertThatThrownBy(() ->
                    FolderService.detectCycle(a.getId(), c.getId(), index))
                    .isInstanceOf(FolderCycleDetectedException.class);
        }

        @Test
        void detectCycleNoCycleAllowed() {
            Folder a = makeFolder("A");
            Folder b = makeFolder("B");
            Map<String, Folder> index = Map.of(a.getId(), a, b.getId(), b);

            FolderService.detectCycle(a.getId(), b.getId(), index);
        }

        @Test
        void calculateMaxSubtreeDepthSingleNode() {
            Folder f = makeFolder("Single");
            Map<String, Folder> index = Map.of(f.getId(), f);

            assertThat(FolderService.calculateMaxSubtreeDepth(f.getId(), index))
                    .isEqualTo(1);
        }

        @Test
        void calculateMaxSubtreeDepthMultiLevel() {
            Folder root = makeFolder("Root");
            Folder l2a = makeFolderWithParent("L2a", root.getId());
            Folder l2b = makeFolderWithParent("L2b", root.getId());
            Folder l3 = makeFolderWithParent("L3", l2a.getId());

            Map<String, Folder> index = new HashMap<>();
            index.put(root.getId(), root);
            index.put(l2a.getId(), l2a);
            index.put(l2b.getId(), l2b);
            index.put(l3.getId(), l3);

            assertThat(FolderService.calculateMaxSubtreeDepth(root.getId(), index))
                    .isEqualTo(3);
        }

        @Test
        void collectSubtreeIdsSingleFolder() {
            Folder f = makeFolder("Single");

            List<String> ids = FolderService.collectSubtreeIds(
                    f.getId(), List.of(f));

            assertThat(ids).containsExactly(f.getId());
        }

        @Test
        void collectSubtreeIdsMultiLevel() {
            Folder root = makeFolder("Root");
            Folder child = makeFolderWithParent("Child", root.getId());
            Folder grandchild = makeFolderWithParent("Grandchild", child.getId());
            Folder unrelated = makeFolder("Unrelated");

            List<String> ids = FolderService.collectSubtreeIds(
                    root.getId(), List.of(root, child, grandchild, unrelated));

            assertThat(ids).containsExactlyInAnyOrder(
                    root.getId(), child.getId(), grandchild.getId());
            assertThat(ids).doesNotContain(unrelated.getId());
        }
    }

    @Nested
    class ItemParsing {

        @Test
        void parseNullReturnsEmpty() {
            assertThat(service.parseItems(null)).isEmpty();
        }

        @Test
        void parseBlankReturnsEmpty() {
            assertThat(service.parseItems("  ")).isEmpty();
        }

        @Test
        void parseValidJson() {
            String json = "[{\"type\":\"conversation\",\"id\":\"c1\"}]";
            List<FolderItem> items = service.parseItems(json);
            assertThat(items).hasSize(1);
            assertThat(items.get(0).type()).isEqualTo("conversation");
            assertThat(items.get(0).id()).isEqualTo("c1");
        }

        @Test
        void parseInvalidJsonThrows() {
            assertThatThrownBy(() -> service.parseItems("{invalid"))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("Invalid folder items JSON");
        }

        @Test
        void parseItemWithEmptyIdThrows() {
            assertThatThrownBy(() ->
                    service.parseItems("[{\"type\":\"conversation\",\"id\":\"\"}]"))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("ID must not be empty");
        }

        @Test
        void parseItemWithDuplicateIdThrows() {
            String json = "[{\"type\":\"conversation\",\"id\":\"c1\"},"
                    + "{\"type\":\"conversation\",\"id\":\"c1\"}]";
            assertThatThrownBy(() -> service.parseItems(json))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("Duplicate");
        }

        @Test
        void serializeRoundTrip() {
            List<FolderItem> items = List.of(
                    new FolderItem("conversation", "c1"),
                    new FolderItem("file", "f1"));
            String json = service.serializeItems(items);
            List<FolderItem> parsed = service.parseItems(json);
            assertThat(parsed).hasSize(2);
            assertThat(parsed.get(0).type()).isEqualTo("conversation");
            assertThat(parsed.get(1).type()).isEqualTo("file");
        }
    }
}
