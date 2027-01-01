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

import { readModelPages } from '#lib/model/pages.ts';
import { api } from '#lib/api/client.ts';
import type {
	FederationProviderRequest,
	FederationProviderResponse,
	TelemetryResponse,
	AdminCustomInstructionsResponse,
	ToolServerRequest,
	ToolServerResponse,
	ConnectionVerifyResponse,
	ToolDiscoveryResponse,
	HealthCheckResponse,
	AdminModelResponse,
	AdminCreateModelRequest,
	AdminUpdateModelRequest,
	ProviderConnectionRequest,
	ProviderConnectionResponse,
	ConnectionTestResult,
	UserAdminResponse,
	UserAdminPage,
	UpdateUserAdminRequest,
	AdminConfigEntry,
	AdminConfigWriteRequest
} from './types.ts';

const FEDERATION_BASE = '/api/admin/federation/providers';
const USERS_BASE = '/api/admin/users';
const TELEMETRY_BASE = '/api/admin/context-engine/telemetry';
const TOOL_SERVERS_BASE = '/api/admin/tool-servers';
const MODELS_BASE = '/api/models';
const LLM_PROVIDERS_BASE = '/api/admin/llm-providers';
const CONFIG_BASE = '/api/admin/config';

export type PromptDefaults = {
	preferences: Record<string, string>;
	memory: import('./types.ts').PersonalMemoryConfig;
	background: import('./types.ts').BackgroundTasksConfig;
	profiles: { id: string; label: string; text: string }[];
	core: string;
	behavior: string;
};
export const adminApi = {
	personalToolDefaults() {
		return api.get<import('./types.ts').PersonalToolServersConfig>(
			`${CONFIG_BASE}/personal-tool-servers/defaults`
		);
	},
	async allowsNewLiterals(): Promise<boolean> {
		const config = await api.get<{ allowNewLiterals: boolean }>(
			`${LLM_PROVIDERS_BASE}/credential-policy`
		);
		return config.allowNewLiterals === true;
	},
	promptDefaults(): Promise<PromptDefaults> {
		return api.get<PromptDefaults>(`${CONFIG_BASE}/prompts/builtins`);
	},
	async listFederationProviders() {
		const { data, headers } =
			await api.getWithHeaders<FederationProviderResponse[]>(FEDERATION_BASE);
		return { providers: data, saml: headers.get('X-Saml-Enabled') === 'true' };
	},

	getFederationProvider(id: string): Promise<FederationProviderResponse> {
		return api.get<FederationProviderResponse>(`${FEDERATION_BASE}/${encodeURIComponent(id)}`);
	},

	createFederationProvider(req: FederationProviderRequest): Promise<FederationProviderResponse> {
		return api.post<FederationProviderResponse>(FEDERATION_BASE, req);
	},

	updateFederationProvider(
		id: string,
		req: FederationProviderRequest
	): Promise<FederationProviderResponse> {
		return api.put<FederationProviderResponse>(`${FEDERATION_BASE}/${encodeURIComponent(id)}`, req);
	},

	deleteFederationProvider(id: string): Promise<void> {
		return api.delete<void>(`${FEDERATION_BASE}/${encodeURIComponent(id)}`);
	},

	createUser(body: {
		email: string;
		password: string;
		displayName: string;
		role: UserAdminResponse['role'];
	}) {
		return api.post<UserAdminResponse>(USERS_BASE, body);
	},
	listUsers(params?: { page?: number; size?: number; query?: string }): Promise<UserAdminPage> {
		const searchParams = new URLSearchParams();
		if (params?.query) searchParams.set('query', params.query);
		if (params?.page !== undefined) searchParams.set('page', String(params.page));
		if (params?.size !== undefined) searchParams.set('size', String(params.size));
		const query = searchParams.toString();
		return api.get<UserAdminPage>(`${USERS_BASE}${query ? `?${query}` : ''}`);
	},

	getUser(userId: string): Promise<UserAdminResponse> {
		return api.get<UserAdminResponse>(`${USERS_BASE}/${encodeURIComponent(userId)}`);
	},

	updateUser(userId: string, req: UpdateUserAdminRequest): Promise<UserAdminResponse> {
		return api.patch<UserAdminResponse>(`${USERS_BASE}/${encodeURIComponent(userId)}`, req);
	},

	disableUser(userId: string): Promise<void> {
		return api.post<void>(`${USERS_BASE}/${encodeURIComponent(userId)}/disable`);
	},

	enableUser(userId: string): Promise<void> {
		return api.post<void>(`${USERS_BASE}/${encodeURIComponent(userId)}/enable`);
	},

	unlockUser(userId: string): Promise<void> {
		return api.post<void>(`${USERS_BASE}/${encodeURIComponent(userId)}/unlock`);
	},

	getUserCustomInstructions(userId: string): Promise<AdminCustomInstructionsResponse> {
		return api.get<AdminCustomInstructionsResponse>(
			`${USERS_BASE}/${encodeURIComponent(userId)}/custom-instructions`
		);
	},

	getTelemetry(params?: { limit?: number; groupByModel?: boolean }): Promise<TelemetryResponse> {
		const searchParams = new URLSearchParams();
		if (params?.limit !== undefined) searchParams.set('limit', String(params.limit));
		if (params?.groupByModel) searchParams.set('group-by-model', 'true');
		const query = searchParams.toString();
		return api.get<TelemetryResponse>(`${TELEMETRY_BASE}${query ? `?${query}` : ''}`);
	},

	listToolServers(): Promise<ToolServerResponse[]> {
		return api.get<ToolServerResponse[]>(TOOL_SERVERS_BASE);
	},

	getToolServer(id: string): Promise<ToolServerResponse> {
		return api.get<ToolServerResponse>(`${TOOL_SERVERS_BASE}/${encodeURIComponent(id)}`);
	},

	createToolServer(req: ToolServerRequest): Promise<ToolServerResponse> {
		return api.post<ToolServerResponse>(TOOL_SERVERS_BASE, req);
	},

	updateToolServer(id: string, req: ToolServerRequest): Promise<ToolServerResponse> {
		return api.put<ToolServerResponse>(`${TOOL_SERVERS_BASE}/${encodeURIComponent(id)}`, req);
	},

	deleteToolServer(id: string): Promise<void> {
		return api.delete<void>(`${TOOL_SERVERS_BASE}/${encodeURIComponent(id)}`);
	},

	verifyToolServer(id: string): Promise<ConnectionVerifyResponse> {
		return api.post<ConnectionVerifyResponse>(
			`${TOOL_SERVERS_BASE}/${encodeURIComponent(id)}/verify`
		);
	},

	discoverToolServerTools(id: string): Promise<ToolDiscoveryResponse> {
		return api.post<ToolDiscoveryResponse>(
			`${TOOL_SERVERS_BASE}/${encodeURIComponent(id)}/discover`
		);
	},

	getToolServerHealth(id: string): Promise<HealthCheckResponse> {
		return api.get<HealthCheckResponse>(`${TOOL_SERVERS_BASE}/${encodeURIComponent(id)}/health`);
	},

	checkToolServerHealth(id: string): Promise<HealthCheckResponse> {
		return api.post<HealthCheckResponse>(
			`${TOOL_SERVERS_BASE}/${encodeURIComponent(id)}/health/check`
		);
	},

	listModels(current: () => boolean): Promise<AdminModelResponse[]> {
		return readModelPages<AdminModelResponse>('includeDeleted', current);
	},

	createModel(req: AdminCreateModelRequest): Promise<AdminModelResponse> {
		return api.post<AdminModelResponse>(MODELS_BASE, req);
	},

	updateModel(id: string, req: AdminUpdateModelRequest): Promise<AdminModelResponse> {
		return api.patch<AdminModelResponse>(`${MODELS_BASE}/${encodeURIComponent(id)}`, req);
	},

	deleteModel(id: string): Promise<void> {
		return api.post<void>(`${MODELS_BASE}/${encodeURIComponent(id)}/delete`);
	},

	reassign(id: string, previous: string, target: number) {
		return api.post<AdminModelResponse>(
			MODELS_BASE + '/' + encodeURIComponent(id) + '/connection',
			{ previous, target }
		);
	},
	restoreModel(id: string): Promise<AdminModelResponse> {
		return api.post<AdminModelResponse>(`${MODELS_BASE}/${encodeURIComponent(id)}/restore`);
	},

	setDefaultModel(id: string): Promise<AdminModelResponse> {
		return api.post<AdminModelResponse>(`${MODELS_BASE}/${encodeURIComponent(id)}/default`);
	},

	providerLimits() {
		return api.get<{ connect: number; read: number }>(LLM_PROVIDERS_BASE + '/limits');
	},
	listLlmProviders(): Promise<ProviderConnectionResponse[]> {
		return api.get<ProviderConnectionResponse[]>(LLM_PROVIDERS_BASE);
	},

	createLlmProvider(req: ProviderConnectionRequest): Promise<ProviderConnectionResponse> {
		return api.post<ProviderConnectionResponse>(LLM_PROVIDERS_BASE, req);
	},

	updateLlmProvider(
		index: number,
		req: ProviderConnectionRequest
	): Promise<ProviderConnectionResponse> {
		return api.put<ProviderConnectionResponse>(`${LLM_PROVIDERS_BASE}/${index}`, req);
	},

	deleteLlmProvider(index: number): Promise<void> {
		return api.delete<void>(`${LLM_PROVIDERS_BASE}/${index}`);
	},

	testLlmProvider(index: number, model?: string): Promise<ConnectionTestResult> {
		return api.post<ConnectionTestResult>(
			`${LLM_PROVIDERS_BASE}/${index}/test` + (model ? '?model=' + encodeURIComponent(model) : '')
		);
	},

	checkWebSearch(version: string) {
		return api.post<{ success: boolean; message: string }>(
			'/api/admin/web-search/check?version=' + encodeURIComponent(version)
		);
	},
	getConfig<T = unknown>(key: string): Promise<AdminConfigEntry<T>> {
		return api.get<AdminConfigEntry<T>>(`${CONFIG_BASE}/${encodeURIComponent(key)}`);
	},

	writeConfig<T = unknown>(
		key: string,
		req: AdminConfigWriteRequest<T>
	): Promise<AdminConfigEntry<T>> {
		return api.put<AdminConfigEntry<T>>(`${CONFIG_BASE}/${encodeURIComponent(key)}`, req);
	},

	personalStats() {
		return api.get<{ totalServers: number; totalTrustPreferences: number }>(
			'/api/admin/personal-tool-servers/stats'
		);
	},
	personalServers(id: string) {
		return api.get<{ displayName: string; enabled: boolean }[]>(
			'/api/admin/personal-tool-servers/users/' + encodeURIComponent(id)
		);
	},
	history(key: string) {
		return api.get<
			Array<{ action: string; actorId: string; actorName?: string; timestamp: string }>
		>(CONFIG_BASE + '/' + encodeURIComponent(key) + '/history');
	},
	resetConfig(key: string, version: string) {
		return api.post(
			CONFIG_BASE +
				'/' +
				encodeURIComponent(key) +
				'/reset?expectedVersion=' +
				encodeURIComponent(version)
		);
	},
	deleteConfig(key: string, version: string): Promise<void> {
		return api.delete<void>(
			`${CONFIG_BASE}/${encodeURIComponent(key)}?expectedVersion=${encodeURIComponent(version)}`
		);
	}
};
