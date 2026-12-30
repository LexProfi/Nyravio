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
	ApprovalRequest,
	ApprovalDecisionType,
	TrustLevel,
	ToolTrustPreference
} from './types.ts';

export async function submitApprovalDecision(
	approvalId: string,
	decision: ApprovalDecisionType,
	trustLevelGrant?: TrustLevel
): Promise<void> {
	await api.post(`/api/tool-approvals/${approvalId}`, {
		decision,
		trustLevelGrant: trustLevelGrant ?? null
	});
}

export function recoverApproval(thread: string, id: string) {
	return api.get<ApprovalRequest | undefined>(
		`/api/tool-approvals/${encodeURIComponent(id)}/threads/${encodeURIComponent(thread)}`
	);
}

export function approvalStatus(id: string) {
	return api.get<{ state: string; expiresAt: number; serverTime: number; ceiling: TrustLevel }>(
		`/api/tool-approvals/${encodeURIComponent(id)}`
	);
}

export function trustPolicy() {
	return api.get<{ ceiling: TrustLevel; temporaryTools: string[]; refreshAfterMs?: number | null }>(
		'/api/user/tool-trust/policy'
	);
}

export async function listTrustPreferences(): Promise<ToolTrustPreference[]> {
	return api.get<ToolTrustPreference[]>('/api/user/tool-trust');
}

export async function setTrustPreference(
	qualifiedToolName: string,
	trustLevel: TrustLevel
): Promise<void> {
	await api.put(`/api/user/tool-trust/${encodeURIComponent(qualifiedToolName)}`, {
		trustLevel
	});
}

export async function revokeTrust(qualifiedToolName: string): Promise<void> {
	await api.delete(`/api/user/tool-trust/${encodeURIComponent(qualifiedToolName)}`);
}

export async function revokeAllTrust(): Promise<void> {
	await api.delete('/api/user/tool-trust');
}
