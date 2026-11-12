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
	PersonalToolServerRequest,
	PersonalToolServerResponse,
	ConnectionVerifyResponse,
	ToolDiscoveryResponse
} from './types.ts';

const BASE = '/api/user/tool-servers';

export function listPersonalToolServers(): Promise<PersonalToolServerResponse[]> {
	return api.get<PersonalToolServerResponse[]>(BASE);
}

export function getPersonalToolServer(id: string): Promise<PersonalToolServerResponse> {
	return api.get<PersonalToolServerResponse>(`${BASE}/${encodeURIComponent(id)}`);
}

export function createPersonalToolServer(
	req: PersonalToolServerRequest
): Promise<PersonalToolServerResponse> {
	return api.post<PersonalToolServerResponse>(BASE, req);
}

export function updatePersonalToolServer(
	id: string,
	req: PersonalToolServerRequest
): Promise<PersonalToolServerResponse> {
	return api.put<PersonalToolServerResponse>(`${BASE}/${encodeURIComponent(id)}`, req);
}

export function deletePersonalToolServer(id: string): Promise<void> {
	return api.delete<void>(`${BASE}/${encodeURIComponent(id)}`);
}

export function verifyPersonalToolServer(id: string): Promise<ConnectionVerifyResponse> {
	return api.post<ConnectionVerifyResponse>(`${BASE}/${encodeURIComponent(id)}/verify`);
}

export function discoverPersonalToolServerTools(id: string): Promise<ToolDiscoveryResponse> {
	return api.post<ToolDiscoveryResponse>(`${BASE}/${encodeURIComponent(id)}/discover`);
}

export interface McpOAuthStartResponse {
	authorizationUrl: string;
	issuer: string;
}

export function startMcpOAuth(id: string): Promise<McpOAuthStartResponse> {
	return api.post<McpOAuthStartResponse>(
		`/api/user/mcp-oauth/${encodeURIComponent(id)}/start`
	);
}
