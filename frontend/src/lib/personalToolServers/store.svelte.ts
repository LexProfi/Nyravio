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

import type {
	PersonalToolServerRequest,
	PersonalToolServerResponse,
	ConnectionVerifyResponse,
	ToolDiscoveryResponse
} from './types.ts';
import * as personalApi from './api.ts';
import { authService } from '#lib/auth/service.svelte.ts';
import { registerSessionStore } from '#lib/session/registry.ts';

let servers: PersonalToolServerResponse[] = $state([]);
let isLoading = $state(false);
let error: string | null = $state(null);

async function loadServers(): Promise<void> {
	const guard = authService.createSessionGuard();
	isLoading = true;
	error = null;
	try {
		const result = await personalApi.listPersonalToolServers();
		if (!guard.isValid()) return;
		servers = result;
	} catch {
		if (!guard.isValid()) return;
		error = 'Failed to load personal tool servers.';
	} finally {
		if (guard.isValid()) {
			isLoading = false;
		}
	}
}

async function createServer(req: PersonalToolServerRequest): Promise<PersonalToolServerResponse> {
	try {
		const created = await personalApi.createPersonalToolServer(req);
		await loadServers();
		return created;
	} catch (e) {
		const msg = e instanceof Error ? e.message : 'Failed to create tool server.';
		throw new Error(msg, { cause: e });
	}
}

async function updateServer(
	id: string,
	req: PersonalToolServerRequest
): Promise<PersonalToolServerResponse> {
	const guard = authService.createSessionGuard();
	try {
		const updated = await personalApi.updatePersonalToolServer(id, req);
		if (!guard.isValid()) return updated;
		const idx = servers.findIndex((s) => s.id === id);
		if (idx !== -1) {
			servers[idx] = updated;
		}
		return updated;
	} catch (e) {
		const msg = e instanceof Error ? e.message : 'Failed to update tool server.';
		throw new Error(msg, { cause: e });
	}
}

async function deleteServer(id: string): Promise<void> {
	const guard = authService.createSessionGuard();
	try {
		await personalApi.deletePersonalToolServer(id);
		if (!guard.isValid()) return;
		servers = servers.filter((s) => s.id !== id);
	} catch {
		throw new Error('Failed to delete tool server.');
	}
}

async function verifyServer(id: string): Promise<ConnectionVerifyResponse> {
	return personalApi.verifyPersonalToolServer(id);
}

async function discoverTools(id: string): Promise<ToolDiscoveryResponse> {
	return personalApi.discoverPersonalToolServerTools(id);
}

function clearOnLogout(): void {
	servers = [];
	isLoading = false;
	error = null;
}

registerSessionStore(clearOnLogout);

export const personalToolServerStore = {
	get servers() {
		return servers;
	},
	get isLoading() {
		return isLoading;
	},
	get error() {
		return error;
	},
	loadServers,
	createServer,
	updateServer,
	deleteServer,
	verifyServer,
	discoverTools,
	clearOnLogout
};
