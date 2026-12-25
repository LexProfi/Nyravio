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
import { it, expect, vi } from 'vitest';
import { AdminCatalogs } from './catalogs';
import type { ProviderConnectionResponse } from './types';

vi.mock('#lib/auth/service.svelte.ts', () => ({
	authService: {
		createSessionGuard: () => ({ signal: new AbortController().signal, isValid: () => true })
	}
}));
vi.mock('#lib/model/store.svelte.ts', () => ({
	modelStore: { models: [], refreshModels: vi.fn() }
}));
vi.mock('./api.ts', () => ({ adminApi: { listModels: vi.fn() } }));
vi.mock('./groupApi.ts', () => ({ groupApi: { listGroups: vi.fn() } }));

it('retains protocol guidance without copying header values into the provider catalog', () => {
	const catalogs = new AdminCatalogs();
	const connection: ProviderConnectionResponse = {
		providerType: 'LOCAL',
		connectionIndex: 1,
		baseUrl: 'https://example.test',
		credentialHint: null,
		authStrategy: 'NONE',
		enabled: true,
		allowedModels: null,
		tags: null,
		timeouts: null,
		customHeaders: { 'X-Example': 'private' },
		protocolOptions: [
			{
				flag: 'LOCAL_TOP_K',
				label: 'Allow top_k',
				hint: 'Requires support',
				compatibility: true,
				protocols: ['LOCAL']
			}
		]
	};
	catalogs.saveProvider(connection);
	expect(catalogs.providers.items[0]?.protocolOptions).toEqual(connection.protocolOptions);
	expect(catalogs.providers.items[0]?.customHeaders).toEqual({ 'X-Example': '' });
	catalogs.dispose();
});
