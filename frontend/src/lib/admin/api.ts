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
	FederationProviderRequest,
	FederationProviderResponse,
	TelemetryResponse,
	AdminCustomInstructionsResponse
} from './types.ts';

const FEDERATION_BASE = '/api/admin/federation/providers';
const USERS_BASE = '/api/admin/users';
const TELEMETRY_BASE = '/api/admin/context-engine/telemetry';

export const adminApi = {
	listFederationProviders(): Promise<FederationProviderResponse[]> {
		return api.get<FederationProviderResponse[]>(FEDERATION_BASE);
	},

	getFederationProvider(id: string): Promise<FederationProviderResponse> {
		return api.get<FederationProviderResponse>(`${FEDERATION_BASE}/${encodeURIComponent(id)}`);
	},

	createFederationProvider(
		req: FederationProviderRequest
	): Promise<FederationProviderResponse> {
		return api.post<FederationProviderResponse>(FEDERATION_BASE, req);
	},

	updateFederationProvider(
		id: string,
		req: FederationProviderRequest
	): Promise<FederationProviderResponse> {
		return api.put<FederationProviderResponse>(
			`${FEDERATION_BASE}/${encodeURIComponent(id)}`,
			req
		);
	},

	deleteFederationProvider(id: string): Promise<void> {
		return api.delete<void>(`${FEDERATION_BASE}/${encodeURIComponent(id)}`);
	},

	unlockUser(userId: string): Promise<void> {
		return api.post<void>(`${USERS_BASE}/${encodeURIComponent(userId)}/unlock`);
	},

	getUserCustomInstructions(userId: string): Promise<AdminCustomInstructionsResponse> {
		return api.get<AdminCustomInstructionsResponse>(
			`${USERS_BASE}/${encodeURIComponent(userId)}/custom-instructions`
		);
	},

	getTelemetry(params?: {
		limit?: number;
		groupByModel?: boolean;
	}): Promise<TelemetryResponse> {
		const searchParams = new URLSearchParams();
		if (params?.limit !== undefined) searchParams.set('limit', String(params.limit));
		if (params?.groupByModel) searchParams.set('group-by-model', 'true');
		const query = searchParams.toString();
		return api.get<TelemetryResponse>(`${TELEMETRY_BASE}${query ? `?${query}` : ''}`);
	}
};
