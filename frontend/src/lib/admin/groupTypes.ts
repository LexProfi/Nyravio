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

export interface GroupResponse {
	id: string;
	name: string;
	description: string | null;
	createdBy: string;
	memberCount: number;
	createdAt: string;
	updatedAt: string;
}

export interface CreateGroupRequest {
	name: string;
	description?: string;
}

export interface UpdateGroupRequest {
	name: string;
	description?: string;
}

export interface GroupMemberResponse {
	displayName?: string;
	id: string;
	userId: string;
	roleLabel: string | null;
	createdAt: string;
}

export interface AddMemberRequest {
	userId: string;
}

export type GranteeType = 'USER' | 'GROUP';
export type GrantType = 'GRANT' | 'DENY';

export type Permission =
	| 'READ_MODELS'
	| 'WRITE_MODELS'
	| 'READ_USERS'
	| 'MANAGE_USERS'
	| 'DELETE_USERS'
	| 'MANAGE_GROUPS'
	| 'MANAGE_INTEGRATIONS'
	| 'TENANT_ADMIN';

export const ALL_PERMISSIONS: Permission[] = [
	'READ_MODELS',
	'WRITE_MODELS',
	'READ_USERS',
	'MANAGE_USERS',
	'DELETE_USERS',
	'MANAGE_GROUPS',
	'MANAGE_INTEGRATIONS',
	'TENANT_ADMIN'
];

export const PERMISSION_LABELS: Record<Permission, string> = {
	READ_MODELS: 'Read Models',
	WRITE_MODELS: 'Write Models',
	READ_USERS: 'Read Users',
	MANAGE_USERS: 'Manage Users',
	DELETE_USERS: 'Delete Users',
	MANAGE_GROUPS: 'Manage Groups',
	MANAGE_INTEGRATIONS: 'Manage Integrations',
	TENANT_ADMIN: 'Tenant Admin'
};

export interface PermissionGrantRequest {
	granteeType: GranteeType;
	granteeId: string;
	permission: Permission;
	grantType: GrantType;
}

export interface PermissionGrantResponse {
	id: string;
	granteeType: GranteeType;
	granteeId: string;
	permission: Permission;
	grantType: GrantType;
	createdAt: string;
}

export interface EffectivePermissionsResponse {
	userId: string;
	permissions: Permission[];
}
