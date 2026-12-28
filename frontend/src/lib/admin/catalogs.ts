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
import { Catalog } from '#lib/catalog.svelte.ts';
import { authService } from '#lib/auth/service.svelte.ts';
import { modelStore } from '#lib/model/store.svelte.ts';
import { adminApi } from './api.ts';
import { groupApi } from './groupApi.ts';
import type { AdminModelResponse, ProviderConnectionResponse } from './types.ts';

// Only header names are needed to edit an existing connection.
function providerRow(p: ProviderConnectionResponse): ProviderConnectionResponse {
	return {
		connectionIndex: p.connectionIndex,
		connectionName: p.connectionName,
		managedCredential: p.managedCredential,
		providerType: p.providerType,
		protocolOptions: p.protocolOptions,
		baseUrl: p.baseUrl,
		enabled: p.enabled,
		authStrategy: p.authStrategy,
		allowedModels: p.allowedModels,
		tags: p.tags,
		timeouts: p.timeouts,
		credentialHint: p.credentialHint,
		customHeaders: p.customHeaders
			? Object.fromEntries(Object.keys(p.customHeaders).map((key) => [key, '']))
			: null
	};
}

export class AdminCatalogs {
	private session = authService.createSessionGuard();
	readonly models = new Catalog<AdminModelResponse>(adminApi.listModels);
	readonly groups = new Catalog(groupApi.listGroups);
	readonly providers = new Catalog(async () =>
		(await adminApi.listLlmProviders()).map(providerRow)
	);

	constructor() {
		this.session.signal.addEventListener('abort', this.dispose, { once: true });
	}
	dispose = () => {
		this.session.signal.removeEventListener('abort', this.dispose);
		this.models.reset();
		this.groups.reset();
		this.providers.reset();
	};
	valid() {
		return this.session.isValid();
	}

	saveProvider(provider: ProviderConnectionResponse) {
		const row = providerRow(provider);
		const old = this.providers.items.find((p) => p.connectionIndex === row.connectionIndex);
		this.providers.update((rows) =>
			old ? rows.map((p) => (p === old ? row : p)) : [...rows, row]
		);
		if (!row.enabled) {
			modelStore.connectionDisabled(row.connectionIndex);
			return;
		}
		const allowlistChanged =
			JSON.stringify(old?.allowedModels ?? []) !== JSON.stringify(row.allowedModels ?? []);
		const binding = String(row.connectionIndex);
		if (
			(!old?.enabled || allowlistChanged) &&
			(!modelStore.models.length ||
				!this.models.loaded ||
				this.models.items.some(
					(m) => !m.deleted && (!m.providerConnectionId || m.providerConnectionId === binding)
				))
		) {
			void modelStore.refreshModels(
				(m) => !m.providerConnectionId || m.providerConnectionId === binding
			);
		}
	}

	deleteProvider(index: number) {
		this.providers.update((rows) => rows.filter((p) => p.connectionIndex !== index));
		modelStore.connectionDisabled(index);
	}

	saveModel(next: AdminModelResponse) {
		const old = this.models.items.find((m) => m.id === next.id);
		this.models.update((rows) => [
			...rows
				.filter((m) => m.id !== next.id)
				.map((m) => (next.defaultModel && m.defaultModel ? { ...m, defaultModel: false } : m)),
			next
		]);
		if (
			!old ||
			old.deleted ||
			old.visibility !== next.visibility ||
			old.accessGroupIds !== next.accessGroupIds ||
			old.providerConnectionId !== next.providerConnectionId ||
			old.baseModelId !== next.baseModelId
		) {
			// A changed binding or ACL must be admitted by the caller's own catalog.
			void modelStore.refreshModels((row) => row.id === next.id);
		} else modelStore.updateModel(next);
	}

	deleteModel(id: string) {
		this.models.update((rows) =>
			rows.map((m) => (m.id === id ? { ...m, deleted: true, defaultModel: false } : m))
		);
		modelStore.removeModel(id);
	}
}
