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

import { api } from '#lib/api/client.ts';
import type {
	GroupResponse,
	CreateGroupRequest,
	UpdateGroupRequest,
	GroupMemberResponse,
	AddMemberRequest,
	PermissionGrantResponse,
	PermissionGrantRequest,
	EffectivePermissionsResponse,
	GranteeType
} from './groupTypes.ts';

const GROUPS = '/api/groups';
const PERMISSIONS = '/api/permissions';

export const groupApi = {
	listGroups(): Promise<GroupResponse[]> {
		return api.get<GroupResponse[]>(GROUPS);
	},

	createGroup(req: CreateGroupRequest): Promise<GroupResponse> {
		return api.post<GroupResponse>(GROUPS, req);
	},

	updateGroup(id: string, req: UpdateGroupRequest): Promise<GroupResponse> {
		return api.put<GroupResponse>(`${GROUPS}/${encodeURIComponent(id)}`, req);
	},

	deleteGroup(id: string): Promise<void> {
		return api.delete(`${GROUPS}/${encodeURIComponent(id)}`);
	},

	listMembers(groupId: string): Promise<GroupMemberResponse[]> {
		return api.get<GroupMemberResponse[]>(`${GROUPS}/${encodeURIComponent(groupId)}/members`);
	},

	addMember(groupId: string, req: AddMemberRequest): Promise<GroupMemberResponse> {
		return api.post<GroupMemberResponse>(`${GROUPS}/${encodeURIComponent(groupId)}/members`, req);
	},

	removeMember(groupId: string, userId: string): Promise<void> {
		return api.delete(
			`${GROUPS}/${encodeURIComponent(groupId)}/members/${encodeURIComponent(userId)}`
		);
	},

	listGrants(granteeType: GranteeType, granteeId: string): Promise<PermissionGrantResponse[]> {
		const params = new URLSearchParams({
			granteeType,
			granteeId
		});
		return api.get<PermissionGrantResponse[]>(`${PERMISSIONS}/grants?${params.toString()}`);
	},

	createGrant(req: PermissionGrantRequest): Promise<PermissionGrantResponse> {
		return api.post<PermissionGrantResponse>(`${PERMISSIONS}/grants`, req);
	},

	revokeGrant(id: string): Promise<void> {
		return api.delete(`${PERMISSIONS}/grants/${encodeURIComponent(id)}`);
	},

	getEffectivePerms(userId: string): Promise<EffectivePermissionsResponse> {
		return api.get<EffectivePermissionsResponse>(
			`${PERMISSIONS}/effective/${encodeURIComponent(userId)}`
		);
	}
};
