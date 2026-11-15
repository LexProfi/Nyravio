<!--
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
 -->
<script lang="ts">
	import { onMount } from 'svelte';
	import { toast } from 'svelte-sonner';
	import { adminApi } from '#lib/admin/api.ts';
	import type {
		AdminModelResponse,
		AdminCreateModelRequest,
		AdminUpdateModelRequest,
		ModelVisibility,
		ModelOrigin,
		ProviderConnectionResponse
	} from '#lib/admin/types.ts';
	import { SvelteSet } from 'svelte/reactivity';
	import Spinner from '../Spinner.svelte';
	import Button from '../Button.svelte';
	import ConfirmDialog from '../ConfirmDialog.svelte';

	const CAPABILITY_LABELS: Record<string, string> = {
		TEXT_INPUT: 'Text input',
		TEXT_OUTPUT: 'Text output',
		STREAMING: 'Streaming',
		VISION_INPUT: 'Vision',
		AUDIO_INPUT: 'Audio input',
		AUDIO_OUTPUT: 'Audio output',
		FUNCTION_CALLING: 'Function calling',
		PARALLEL_FUNCTION_CALLING: 'Parallel tools',
		STRUCTURED_OUTPUT_JSON: 'JSON output',
		STRUCTURED_OUTPUT_SCHEMA: 'Schema output',
		REASONING_TRACE: 'Reasoning',
		LONG_CONTEXT: 'Long context',
		WEB_SEARCH: 'Web search',
		CODE_INTERPRETER: 'Code interpreter',
		IMAGE_GENERATION: 'Image generation'
	};

	const ALL_CAPABILITIES = Object.keys(CAPABILITY_LABELS);

	const VISIBILITY_LABELS: Record<ModelVisibility, string> = {
		PRIVATE: 'Private',
		GROUP_RESTRICTED: 'Group restricted',
		TENANT_WIDE: 'Organization',
		OPERATOR_ONLY: 'Operators only'
	};

	const ORIGIN_LABELS: Record<ModelOrigin, string> = {
		DISCOVERED: 'Discovered',
		MANUAL: 'Manual',
		CLONED: 'Cloned',
		IMPORTED: 'Imported'
	};

	let models = $state<AdminModelResponse[]>([]);
	let providers = $state<ProviderConnectionResponse[]>([]);
	let loading = $state(true);
	let error = $state('');

	let showForm = $state(false);
	let editingId = $state<string | null>(null);
	let saving = $state(false);

	let search = $state('');
	let showDeleted = $state(false);

	let formDisplayName = $state('');
	let formBaseModelId = $state('');
	let formShortDescription = $state('');
	let formIconBadge = $state('');
	let formProviderConnectionId = $state('');
	let formCustomSystemPrompt = $state('');
	let formParameterOverrides = $state('');
	let formCapabilities = new SvelteSet<string>();
	let formContextWindow = $state('');
	let formMaxOutputTokens = $state('');
	let formVisibility = $state<ModelVisibility>('TENANT_WIDE');
	let formAccessGroupIds = $state('');
	let formPricingInputPerM = $state('');
	let formPricingOutputPerM = $state('');
	let formCostTier = $state('');
	let formPinned = $state(false);
	let formDisplayOrder = $state('0');
	let formLocked = $state(false);
	let formLongDescription = $state('');
	let formTags = $state('');
	let formMetadata = $state('');

	let expandedGroups = new SvelteSet<string>(['capabilities']);

	let deleteTargetId = $state<string | null>(null);
	let deleteTargetName = $state('');
	let settingDefaultId = $state<string | null>(null);

	const displayModels = $derived.by(() => {
		let result = showDeleted ? models : models.filter((m) => !m.deleted);
		if (search.trim()) {
			const q = search.trim().toLowerCase();
			result = result.filter(
				(m) =>
					m.displayName.toLowerCase().includes(q) ||
					m.baseModelId.toLowerCase().includes(q) ||
					(m.shortDescription?.toLowerCase().includes(q) ?? false)
			);
		}
		return [...result].sort((a, b) => {
			if (a.deleted !== b.deleted) return a.deleted ? 1 : -1;
			if (a.defaultModel !== b.defaultModel) return a.defaultModel ? -1 : 1;
			if (a.pinned !== b.pinned) return a.pinned ? -1 : 1;
			if (a.displayOrder !== b.displayOrder) return a.displayOrder - b.displayOrder;
			return a.displayName.localeCompare(b.displayName);
		});
	});

	onMount(() => {
		loadModels();
	});

	async function loadModels() {
		loading = true;
		error = '';
		try {
			const [modelsResult, providersResult] = await Promise.all([
				adminApi.listModels(),
				adminApi.listLlmProviders().catch(() => [] as ProviderConnectionResponse[])
			]);
			models = modelsResult;
			providers = providersResult;
		} catch (err) {
			error = err instanceof Error ? err.message : 'Failed to load models';
		} finally {
			loading = false;
		}
	}

	function resetForm() {
		formDisplayName = '';
		formBaseModelId = '';
		formShortDescription = '';
		formIconBadge = '';
		formProviderConnectionId = '';
		formCustomSystemPrompt = '';
		formParameterOverrides = '';
		formCapabilities.clear();
		formContextWindow = '';
		formMaxOutputTokens = '';
		formVisibility = 'TENANT_WIDE';
		formAccessGroupIds = '';
		formPricingInputPerM = '';
		formPricingOutputPerM = '';
		formCostTier = '';
		formPinned = false;
		formDisplayOrder = '0';
		formLocked = false;
		formLongDescription = '';
		formTags = '';
		formMetadata = '';
	}

	function openAdd() {
		resetForm();
		editingId = null;
		expandedGroups.clear();
		expandedGroups.add('capabilities');
		showForm = true;
	}

	function openEdit(model: AdminModelResponse) {
		editingId = model.id;
		formDisplayName = model.displayName;
		formBaseModelId = model.baseModelId;
		formShortDescription = model.shortDescription ?? '';
		formIconBadge = model.iconBadge ?? '';
		formProviderConnectionId = model.providerConnectionId ?? '';
		formCustomSystemPrompt = model.customSystemPrompt ?? '';
		formParameterOverrides = model.parameterOverrides ?? '';
		formCapabilities.clear();
		if (model.capabilities) {
			model.capabilities
				.split(',')
				.map((s) => s.trim())
				.filter(Boolean)
				.forEach((c) => formCapabilities.add(c));
		}
		formContextWindow = model.contextWindow != null ? String(model.contextWindow) : '';
		formMaxOutputTokens = model.maxOutputTokens != null ? String(model.maxOutputTokens) : '';
		formVisibility = model.visibility;
		formAccessGroupIds = model.accessGroupIds ?? '';
		formPricingInputPerM = model.pricingInputPerM != null ? String(model.pricingInputPerM) : '';
		formPricingOutputPerM = model.pricingOutputPerM != null ? String(model.pricingOutputPerM) : '';
		formCostTier = model.costTier ?? '';
		formPinned = model.pinned;
		formDisplayOrder = String(model.displayOrder);
		formLocked = model.locked;
		formLongDescription = model.longDescription ?? '';
		formTags = model.tags ?? '';
		formMetadata = model.metadata ?? '';

		expandedGroups.clear();
		expandedGroups.add('capabilities');
		if (model.providerConnectionId) expandedGroups.add('provider');
		expandedGroups.add('access');
		if (model.pricingInputPerM != null || model.pricingOutputPerM != null || model.costTier)
			expandedGroups.add('pricing');
		expandedGroups.add('display');
		if (
			model.customSystemPrompt ||
			model.parameterOverrides ||
			model.longDescription ||
			model.tags ||
			model.metadata
		)
			expandedGroups.add('advanced');

		showForm = true;
	}

	function closeForm() {
		showForm = false;
		editingId = null;
	}

	function optStr(val: string): string | undefined {
		const trimmed = val.trim();
		return trimmed.length > 0 ? trimmed : undefined;
	}

	function isValidJsonOrEmpty(val: string): boolean {
		if (!val.trim()) return true;
		try {
			JSON.parse(val.trim());
			return true;
		} catch {
			return false;
		}
	}

	const paramsJsonError = $derived(
		formParameterOverrides.trim() && !isValidJsonOrEmpty(formParameterOverrides)
			? 'Invalid JSON'
			: ''
	);
	const metadataJsonError = $derived(
		formMetadata.trim() && !isValidJsonOrEmpty(formMetadata) ? 'Invalid JSON' : ''
	);

	const canSave = $derived(
		formDisplayName.trim().length > 0 &&
			formBaseModelId.trim().length > 0 &&
			!paramsJsonError &&
			!metadataJsonError
	);

	function optNum(val: string): number | undefined {
		const n = parseFloat(val);
		return !isNaN(n) ? n : undefined;
	}

	function buildCreateRequest(): AdminCreateModelRequest {
		const req: AdminCreateModelRequest = {
			displayName: formDisplayName.trim(),
			baseModelId: formBaseModelId.trim()
		};
		req.shortDescription = optStr(formShortDescription);
		req.iconBadge = optStr(formIconBadge);
		req.providerConnectionId = optStr(formProviderConnectionId);
		req.customSystemPrompt = optStr(formCustomSystemPrompt);
		req.parameterOverrides = optStr(formParameterOverrides);
		if (formCapabilities.size > 0) req.capabilities = [...formCapabilities].join(',');
		req.contextWindow = optNum(formContextWindow);
		req.maxOutputTokens = optNum(formMaxOutputTokens);
		req.visibility = formVisibility;
		if (formVisibility === 'GROUP_RESTRICTED') req.accessGroupIds = optStr(formAccessGroupIds);
		req.pricingInputPerM = optNum(formPricingInputPerM);
		req.pricingOutputPerM = optNum(formPricingOutputPerM);
		req.costTier = optStr(formCostTier);
		req.longDescription = optStr(formLongDescription);
		req.tags = optStr(formTags);
		req.metadata = optStr(formMetadata);
		return req;
	}

	function buildUpdateRequest(): AdminUpdateModelRequest {
		const req: AdminUpdateModelRequest = {
			displayName: formDisplayName.trim(),
			baseModelId: formBaseModelId.trim(),
			visibility: formVisibility,
			pinned: formPinned,
			displayOrder: parseInt(formDisplayOrder, 10) || 0,
			locked: formLocked
		};
		req.shortDescription = optStr(formShortDescription);
		req.iconBadge = optStr(formIconBadge);
		req.providerConnectionId = optStr(formProviderConnectionId);
		req.customSystemPrompt = optStr(formCustomSystemPrompt);
		req.parameterOverrides = optStr(formParameterOverrides);
		req.capabilities = formCapabilities.size > 0 ? [...formCapabilities].join(',') : undefined;
		req.contextWindow = optNum(formContextWindow);
		req.maxOutputTokens = optNum(formMaxOutputTokens);
		if (formVisibility === 'GROUP_RESTRICTED') req.accessGroupIds = optStr(formAccessGroupIds);
		req.pricingInputPerM = optNum(formPricingInputPerM);
		req.pricingOutputPerM = optNum(formPricingOutputPerM);
		req.costTier = optStr(formCostTier);
		req.longDescription = optStr(formLongDescription);
		req.tags = optStr(formTags);
		req.metadata = optStr(formMetadata);
		return req;
	}

	async function handleSave() {
		if (!canSave || saving) return;
		saving = true;
		try {
			if (editingId) {
				const updated = await adminApi.updateModel(editingId, buildUpdateRequest());
				models = models.map((m) => (m.id === editingId ? updated : m));
				toast.success('Model updated');
			} else {
				const created = await adminApi.createModel(buildCreateRequest());
				models = [...models, created];
				toast.success('Model created');
			}
			closeForm();
		} catch (err) {
			toast.error(err instanceof Error ? err.message : 'Failed to save model');
		} finally {
			saving = false;
		}
	}

	function confirmDelete(model: AdminModelResponse) {
		deleteTargetId = model.id;
		deleteTargetName = model.displayName;
	}

	async function handleDelete() {
		if (!deleteTargetId) return;
		const id = deleteTargetId;
		deleteTargetId = null;
		try {
			await adminApi.deleteModel(id);
			models = models.map((m) => (m.id === id ? { ...m, deleted: true } : m));
			toast.success('Model deleted');
		} catch (err) {
			toast.error(err instanceof Error ? err.message : 'Failed to delete model');
		}
	}

	async function handleSetDefault(model: AdminModelResponse) {
		settingDefaultId = model.id;
		try {
			const updated = await adminApi.setDefaultModel(model.id);
			models = models.map((m) => {
				if (m.id === updated.id) return updated;
				if (m.defaultModel) return { ...m, defaultModel: false };
				return m;
			});
			toast.success(`${model.displayName} set as default`);
		} catch (err) {
			toast.error(err instanceof Error ? err.message : 'Failed to set default model');
		} finally {
			settingDefaultId = null;
		}
	}

	async function handleTogglePin(model: AdminModelResponse) {
		try {
			const updated = await adminApi.updateModel(model.id, { pinned: !model.pinned });
			models = models.map((m) => (m.id === model.id ? updated : m));
		} catch (err) {
			toast.error(err instanceof Error ? err.message : 'Failed to update model');
		}
	}

	async function handleToggleLock(model: AdminModelResponse) {
		try {
			const updated = await adminApi.updateModel(model.id, { locked: !model.locked });
			models = models.map((m) => (m.id === model.id ? updated : m));
		} catch (err) {
			toast.error(err instanceof Error ? err.message : 'Failed to update model');
		}
	}

	async function handleRestore(model: AdminModelResponse) {
		try {
			const updated = await adminApi.restoreModel(model.id);
			models = models.map((m) => (m.id === model.id ? updated : m));
			toast.success(`${model.displayName} restored`);
		} catch (err) {
			toast.error(err instanceof Error ? err.message : 'Failed to restore model');
		}
	}

	function toggleCapability(cap: string) {
		if (formCapabilities.has(cap)) {
			formCapabilities.delete(cap);
		} else {
			formCapabilities.add(cap);
		}
	}

	function toggleGroup(group: string) {
		if (expandedGroups.has(group)) {
			expandedGroups.delete(group);
		} else {
			expandedGroups.add(group);
		}
	}

	function getCapabilityLabels(raw: string | null): string[] {
		if (!raw) return [];
		return raw
			.split(',')
			.map((s) => s.trim())
			.filter(Boolean)
			.map((s) => CAPABILITY_LABELS[s] ?? s);
	}

	function formatTokens(n: number): string {
		if (n >= 1_000_000) return `${(n / 1_000_000).toFixed(1)}M`;
		if (n >= 1_000) return `${Math.round(n / 1_000)}K`;
		return String(n);
	}
</script>

<div class="models-section">
	{#if loading}
		<div class="loading-state"><Spinner size="md" /></div>
	{:else if error}
		<div class="error-state">
			<p>{error}</p>
			<Button variant="secondary" size="sm" onclick={loadModels}>Retry</Button>
		</div>
	{:else}
		<div class="section-toolbar">
			<span class="model-count"
				>{displayModels.length} model{displayModels.length !== 1 ? 's' : ''}</span
			>
			<Button variant="primary" size="sm" onclick={openAdd}>Add model</Button>
		</div>

		{#if models.length > 1}
			<div class="filter-row">
				<input
					type="search"
					class="search-input"
					placeholder="Search by name or base model…"
					bind:value={search}
				/>
				<label class="filter-toggle">
					<input type="checkbox" bind:checked={showDeleted} />
					<span>Deleted</span>
				</label>
			</div>
		{/if}

		{#if displayModels.length === 0}
			<p class="empty-text">
				{models.length === 0 ? 'No models configured yet.' : 'No models match the current filter.'}
			</p>
		{:else}
			<div class="model-list">
				{#each displayModels as model (model.id)}
					<div class="model-card" class:model-deleted={model.deleted}>
						<div class="model-header">
							<div class="model-identity">
								<span class="model-name">{model.displayName}</span>
								{#if model.defaultModel}
									<span class="badge badge-default">Default</span>
								{/if}
								{#if model.pinned}
									<svg
										width="14"
										height="14"
										viewBox="0 0 24 24"
										fill="none"
										stroke="currentColor"
										stroke-width="2"
										stroke-linecap="round"
										stroke-linejoin="round"
										class="icon-indicator"
										aria-label="Pinned"
									>
										<path d="M12 17v5" />
										<path
											d="M9 10.76a2 2 0 0 1-1.11 1.79l-1.78.9A2 2 0 0 0 5 15.24V16a1 1 0 0 0 1 1h12a1 1 0 0 0 1-1v-.76a2 2 0 0 0-1.11-1.79l-1.78-.9A2 2 0 0 1 15 10.76V7a1 1 0 0 1 1-1 2 2 0 0 0 0-4H8a2 2 0 0 0 0 4 1 1 0 0 1 1 1z"
										/>
									</svg>
								{/if}
								{#if model.locked}
									<svg
										width="14"
										height="14"
										viewBox="0 0 24 24"
										fill="none"
										stroke="currentColor"
										stroke-width="2"
										stroke-linecap="round"
										stroke-linejoin="round"
										class="icon-indicator"
										aria-label="Locked"
									>
										<rect width="18" height="11" x="3" y="11" rx="2" ry="2" />
										<path d="M7 11V7a5 5 0 0 1 10 0v4" />
									</svg>
								{/if}
							</div>
							<span class="badge badge-visibility">{VISIBILITY_LABELS[model.visibility]}</span>
						</div>

						<div class="model-meta">
							<span class="model-base-id">{model.baseModelId}</span>
							<span class="badge badge-origin">{ORIGIN_LABELS[model.origin]}</span>
							{#if model.deleted}
								<span class="badge badge-deleted">Deleted</span>
							{/if}
						</div>

						{#if model.shortDescription}
							<p class="model-desc">{model.shortDescription}</p>
						{/if}

						{#if getCapabilityLabels(model.capabilities).length > 0}
							<div class="capability-pills">
								{#each getCapabilityLabels(model.capabilities) as cap (cap)}
									<span class="capability-pill">{cap}</span>
								{/each}
							</div>
						{/if}

						{#if model.contextWindow != null || model.maxOutputTokens != null || model.pricingInputPerM != null}
							<div class="model-stats">
								{#if model.contextWindow != null}
									<span class="stat">{formatTokens(model.contextWindow)} context</span>
								{/if}
								{#if model.maxOutputTokens != null}
									<span class="stat">{formatTokens(model.maxOutputTokens)} output</span>
								{/if}
								{#if model.pricingInputPerM != null && model.pricingOutputPerM != null}
									<span class="stat"
										>${model.pricingInputPerM} / ${model.pricingOutputPerM} per M</span
									>
								{/if}
								{#if model.costTier}
									<span class="stat">{model.costTier}</span>
								{/if}
							</div>
						{/if}

						<div class="model-actions">
							<button type="button" class="action-link" onclick={() => openEdit(model)}>Edit</button
							>
							{#if !model.defaultModel && !model.deleted}
								<button
									type="button"
									class="action-link"
									onclick={() => handleSetDefault(model)}
									disabled={settingDefaultId === model.id}
								>
									{settingDefaultId === model.id ? 'Setting\u2026' : 'Set default'}
								</button>
							{/if}
							{#if !model.deleted}
								<button type="button" class="action-link" onclick={() => handleTogglePin(model)}>
									{model.pinned ? 'Unpin' : 'Pin'}
								</button>
								<button type="button" class="action-link" onclick={() => handleToggleLock(model)}>
									{model.locked ? 'Unlock' : 'Lock'}
								</button>
							{/if}
							{#if model.deleted}
								<button type="button" class="action-link" onclick={() => handleRestore(model)}
									>Restore</button
								>
							{:else}
								<button
									type="button"
									class="action-link destructive"
									onclick={() => confirmDelete(model)}>Delete</button
								>
							{/if}
						</div>
					</div>
				{/each}
			</div>
		{/if}

		{#if showForm}
			<div
				class="form-overlay"
				role="dialog"
				aria-modal="true"
				aria-label={editingId ? 'Edit model' : 'Add model'}
				tabindex="-1"
				onclick={(e) => {
					if (e.target === e.currentTarget) closeForm();
				}}
				onkeydown={(e) => {
					if (e.key === 'Escape') closeForm();
				}}
			>
				<div class="form-card">
					<h3 class="form-title">{editingId ? 'Edit model' : 'Add model'}</h3>
					<form
						onsubmit={(e) => {
							e.preventDefault();
							handleSave();
						}}
						class="form-body"
						novalidate
					>
						<div class="form-row">
							<label class="form-label" for="m-name">Display name *</label>
							<input
								id="m-name"
								type="text"
								class="form-input"
								bind:value={formDisplayName}
								required
							/>
						</div>
						<div class="form-row">
							<label class="form-label" for="m-base">Base model ID *</label>
							<input
								id="m-base"
								type="text"
								class="form-input form-input-mono"
								bind:value={formBaseModelId}
								placeholder="gpt-4o, claude-sonnet-4-6, etc."
								required
							/>
						</div>
						<div class="form-row">
							<label class="form-label" for="m-desc">Short description</label>
							<input id="m-desc" type="text" class="form-input" bind:value={formShortDescription} />
						</div>
						<div class="form-row">
							<label class="form-label" for="m-icon">Icon badge</label>
							<input
								id="m-icon"
								type="text"
								class="form-input"
								bind:value={formIconBadge}
								placeholder="URL or identifier"
							/>
						</div>

						<!-- Capabilities -->
						<div class="form-group">
							<button
								type="button"
								class="form-group-toggle"
								onclick={() => toggleGroup('capabilities')}
								aria-expanded={expandedGroups.has('capabilities')}
							>
								<span class="form-group-label">Capabilities</span>
								<svg
									width="12"
									height="12"
									viewBox="0 0 24 24"
									fill="none"
									stroke="currentColor"
									stroke-width="2"
									stroke-linecap="round"
									stroke-linejoin="round"
									class="form-chevron"
									class:expanded={expandedGroups.has('capabilities')}
									aria-hidden="true"
								>
									<polyline points="6 9 12 15 18 9" />
								</svg>
							</button>
							{#if expandedGroups.has('capabilities')}
								<div class="form-group-fields">
									<div class="cap-grid-header">
										<button
											type="button"
											class="cap-action"
											onclick={() => ALL_CAPABILITIES.forEach((c) => formCapabilities.add(c))}
											>Select all</button
										>
										<button
											type="button"
											class="cap-action"
											onclick={() => formCapabilities.clear()}>Clear</button
										>
									</div>
									<div class="capability-grid">
										{#each ALL_CAPABILITIES as cap (cap)}
											<button
												type="button"
												class="cap-toggle"
												class:cap-active={formCapabilities.has(cap)}
												onclick={() => toggleCapability(cap)}
											>
												{CAPABILITY_LABELS[cap]}
											</button>
										{/each}
									</div>
									<div class="form-row-pair">
										<div class="form-row">
											<label class="form-label" for="m-ctx">Context window</label>
											<input
												id="m-ctx"
												type="text"
												inputmode="numeric"
												class="form-input"
												bind:value={formContextWindow}
												placeholder="128000"
											/>
										</div>
										<div class="form-row">
											<label class="form-label" for="m-out">Max output tokens</label>
											<input
												id="m-out"
												type="text"
												inputmode="numeric"
												class="form-input"
												bind:value={formMaxOutputTokens}
												placeholder="4096"
											/>
										</div>
									</div>
								</div>
							{/if}
						</div>

						<!-- Provider -->
						<div class="form-group">
							<button
								type="button"
								class="form-group-toggle"
								onclick={() => toggleGroup('provider')}
								aria-expanded={expandedGroups.has('provider')}
							>
								<span class="form-group-label">Provider</span>
								<svg
									width="12"
									height="12"
									viewBox="0 0 24 24"
									fill="none"
									stroke="currentColor"
									stroke-width="2"
									stroke-linecap="round"
									stroke-linejoin="round"
									class="form-chevron"
									class:expanded={expandedGroups.has('provider')}
									aria-hidden="true"
								>
									<polyline points="6 9 12 15 18 9" />
								</svg>
							</button>
							{#if expandedGroups.has('provider')}
								<div class="form-group-fields">
									<div class="form-row">
										<label class="form-label" for="m-provider">Provider connection</label>
										<select
											id="m-provider"
											class="form-input"
											bind:value={formProviderConnectionId}
										>
											<option value="">None (use default routing)</option>
											{#each providers.filter((p) => p.enabled) as p (p.connectionIndex)}
												<option value={String(p.connectionIndex)}>
													{p.providerType} #{p.connectionIndex}{p.credentialHint
														? ` — ${p.credentialHint}`
														: ''}
												</option>
											{/each}
										</select>
									</div>
								</div>
							{/if}
						</div>

						<!-- Access control -->
						<div class="form-group">
							<button
								type="button"
								class="form-group-toggle"
								onclick={() => toggleGroup('access')}
								aria-expanded={expandedGroups.has('access')}
							>
								<span class="form-group-label">Access control</span>
								<svg
									width="12"
									height="12"
									viewBox="0 0 24 24"
									fill="none"
									stroke="currentColor"
									stroke-width="2"
									stroke-linecap="round"
									stroke-linejoin="round"
									class="form-chevron"
									class:expanded={expandedGroups.has('access')}
									aria-hidden="true"
								>
									<polyline points="6 9 12 15 18 9" />
								</svg>
							</button>
							{#if expandedGroups.has('access')}
								<div class="form-group-fields">
									<div class="form-row">
										<label class="form-label" for="m-vis">Visibility</label>
										<select id="m-vis" class="form-input" bind:value={formVisibility}>
											<option value="TENANT_WIDE">Organization-wide</option>
											<option value="PRIVATE">Private</option>
											<option value="GROUP_RESTRICTED">Group restricted</option>
											<option value="OPERATOR_ONLY">Operators only</option>
										</select>
									</div>
									{#if formVisibility === 'GROUP_RESTRICTED'}
										<div class="form-row">
											<label class="form-label" for="m-groups">Access group IDs</label>
											<input
												id="m-groups"
												type="text"
												class="form-input form-input-mono"
												bind:value={formAccessGroupIds}
												placeholder="group-1, group-2"
											/>
											<span class="form-hint">JSON array of group identifiers</span>
										</div>
									{/if}
								</div>
							{/if}
						</div>

						<!-- Pricing -->
						<div class="form-group">
							<button
								type="button"
								class="form-group-toggle"
								onclick={() => toggleGroup('pricing')}
								aria-expanded={expandedGroups.has('pricing')}
							>
								<span class="form-group-label">Pricing</span>
								<svg
									width="12"
									height="12"
									viewBox="0 0 24 24"
									fill="none"
									stroke="currentColor"
									stroke-width="2"
									stroke-linecap="round"
									stroke-linejoin="round"
									class="form-chevron"
									class:expanded={expandedGroups.has('pricing')}
									aria-hidden="true"
								>
									<polyline points="6 9 12 15 18 9" />
								</svg>
							</button>
							{#if expandedGroups.has('pricing')}
								<div class="form-group-fields">
									<div class="form-row-pair">
										<div class="form-row">
											<label class="form-label" for="m-price-in">Input (per M tokens)</label>
											<input
												id="m-price-in"
												type="text"
												inputmode="decimal"
												class="form-input"
												bind:value={formPricingInputPerM}
												placeholder="0.15"
											/>
										</div>
										<div class="form-row">
											<label class="form-label" for="m-price-out">Output (per M tokens)</label>
											<input
												id="m-price-out"
												type="text"
												inputmode="decimal"
												class="form-input"
												bind:value={formPricingOutputPerM}
												placeholder="0.60"
											/>
										</div>
									</div>
									<div class="form-row">
										<label class="form-label" for="m-cost">Cost tier</label>
										<input
											id="m-cost"
											type="text"
											class="form-input"
											bind:value={formCostTier}
											placeholder="standard, premium, enterprise"
										/>
									</div>
								</div>
							{/if}
						</div>

						<!-- Display & behavior (edit only) -->
						{#if editingId}
							<div class="form-group">
								<button
									type="button"
									class="form-group-toggle"
									onclick={() => toggleGroup('display')}
									aria-expanded={expandedGroups.has('display')}
								>
									<span class="form-group-label">Display & behavior</span>
									<svg
										width="12"
										height="12"
										viewBox="0 0 24 24"
										fill="none"
										stroke="currentColor"
										stroke-width="2"
										stroke-linecap="round"
										stroke-linejoin="round"
										class="form-chevron"
										class:expanded={expandedGroups.has('display')}
										aria-hidden="true"
									>
										<polyline points="6 9 12 15 18 9" />
									</svg>
								</button>
								{#if expandedGroups.has('display')}
									<div class="form-group-fields">
										<div class="form-row form-row-check">
											<label class="form-label">
												<input type="checkbox" bind:checked={formPinned} />
												Pinned to top of model list
											</label>
										</div>
										<div class="form-row form-row-check">
											<label class="form-label">
												<input type="checkbox" bind:checked={formLocked} />
												Locked (prevents modifications)
											</label>
										</div>
										<div class="form-row">
											<label class="form-label" for="m-order">Display order</label>
											<input
												id="m-order"
												type="text"
												inputmode="numeric"
												class="form-input"
												bind:value={formDisplayOrder}
											/>
										</div>
									</div>
								{/if}
							</div>
						{/if}

						<!-- Advanced -->
						<div class="form-group">
							<button
								type="button"
								class="form-group-toggle"
								onclick={() => toggleGroup('advanced')}
								aria-expanded={expandedGroups.has('advanced')}
							>
								<span class="form-group-label">Advanced</span>
								<svg
									width="12"
									height="12"
									viewBox="0 0 24 24"
									fill="none"
									stroke="currentColor"
									stroke-width="2"
									stroke-linecap="round"
									stroke-linejoin="round"
									class="form-chevron"
									class:expanded={expandedGroups.has('advanced')}
									aria-hidden="true"
								>
									<polyline points="6 9 12 15 18 9" />
								</svg>
							</button>
							{#if expandedGroups.has('advanced')}
								<div class="form-group-fields">
									<div class="form-row">
										<label class="form-label" for="m-sys">Custom system prompt</label>
										<textarea
											id="m-sys"
											class="form-textarea"
											bind:value={formCustomSystemPrompt}
											rows={3}></textarea>
									</div>
									<div class="form-row">
										<label class="form-label" for="m-params">Parameter overrides</label>
										<textarea
											id="m-params"
											class="form-textarea form-textarea-mono"
											bind:value={formParameterOverrides}
											rows={2}
											placeholder={'{"temperature": 0.7}'}></textarea>
										{#if paramsJsonError}
											<span class="form-error">{paramsJsonError}</span>
										{:else}
											<span class="form-hint">JSON object</span>
										{/if}
									</div>
									<div class="form-row">
										<label class="form-label" for="m-long">Long description</label>
										<textarea
											id="m-long"
											class="form-textarea"
											bind:value={formLongDescription}
											rows={3}></textarea>
									</div>
									<div class="form-row">
										<label class="form-label" for="m-tags">Tags</label>
										<input
											id="m-tags"
											type="text"
											class="form-input form-input-mono"
											bind:value={formTags}
											placeholder="production, fast"
										/>
										<span class="form-hint">JSON array</span>
									</div>
									<div class="form-row">
										<label class="form-label" for="m-meta">Metadata</label>
										<textarea
											id="m-meta"
											class="form-textarea form-textarea-mono"
											bind:value={formMetadata}
											rows={2}
											placeholder={'{"key": "value"}'}></textarea>
										{#if metadataJsonError}
											<span class="form-error">{metadataJsonError}</span>
										{:else}
											<span class="form-hint">JSON object</span>
										{/if}
									</div>
								</div>
							{/if}
						</div>

						<div class="form-actions">
							<Button variant="secondary" size="sm" onclick={closeForm}>Cancel</Button>
							<Button
								variant="primary"
								size="sm"
								type="submit"
								disabled={!canSave}
								loading={saving}
							>
								{editingId ? 'Save changes' : 'Create'}
							</Button>
						</div>
					</form>
				</div>
			</div>
		{/if}
	{/if}
</div>

<ConfirmDialog
	open={deleteTargetId !== null}
	title="Delete model"
	message="Are you sure you want to delete {deleteTargetName}? The model will be soft-deleted and can be restored later."
	confirmLabel="Delete"
	variant="destructive"
	onconfirm={handleDelete}
	oncancel={() => (deleteTargetId = null)}
/>

<style>
	.models-section {
		display: flex;
		flex-direction: column;
		gap: var(--space-4);
	}

	.loading-state {
		display: flex;
		justify-content: center;
		padding: var(--space-6) 0;
	}

	.error-state {
		text-align: center;
		padding: var(--space-4);
		color: var(--color-feedback-error-fg);
		font-size: var(--font-size-sm);
	}

	.section-toolbar {
		display: flex;
		align-items: center;
		justify-content: space-between;
	}

	.model-count {
		font-size: var(--font-size-xs);
		color: var(--color-text-tertiary);
	}

	.filter-row {
		display: flex;
		align-items: center;
		gap: var(--space-3);
	}

	.search-input {
		flex: 1;
		padding: var(--space-1_5) var(--space-3);
		border: 1px solid var(--color-border-default);
		border-radius: var(--radius-md);
		background: var(--color-surface-elevated);
		color: var(--color-text-primary);
		font-family: var(--font-sans);
		font-size: var(--font-size-sm);
	}

	.search-input:focus {
		outline: none;
		border-color: var(--color-border-focus);
		box-shadow: 0 0 0 1px var(--color-border-focus);
	}

	.search-input::placeholder {
		color: var(--color-text-disabled);
	}

	.filter-toggle {
		display: flex;
		align-items: center;
		gap: var(--space-1_5);
		font-size: var(--font-size-xs);
		color: var(--color-text-secondary);
		cursor: pointer;
		white-space: nowrap;
	}

	.empty-text {
		font-size: var(--font-size-sm);
		color: var(--color-text-tertiary);
		text-align: center;
		padding: var(--space-6) 0;
		margin: 0;
	}

	/* --- Model cards --- */

	.model-list {
		display: flex;
		flex-direction: column;
		gap: var(--space-3);
	}

	.model-card {
		border: 1px solid var(--color-border-subtle);
		border-radius: var(--radius-md);
		padding: var(--space-3);
		display: flex;
		flex-direction: column;
		gap: var(--space-2);
		transition: opacity var(--duration-fast) var(--ease-out);
	}

	.model-card.model-deleted {
		opacity: 0.5;
	}

	.model-header {
		display: flex;
		align-items: center;
		justify-content: space-between;
		gap: var(--space-2);
	}

	.model-identity {
		display: flex;
		align-items: center;
		gap: var(--space-2);
		min-width: 0;
	}

	.model-name {
		font-size: var(--font-size-sm);
		font-weight: var(--font-weight-medium);
		color: var(--color-text-primary);
		white-space: nowrap;
		overflow: hidden;
		text-overflow: ellipsis;
	}

	.model-deleted .model-name {
		text-decoration: line-through;
	}

	.icon-indicator {
		color: var(--color-text-tertiary);
		flex-shrink: 0;
	}

	.badge {
		font-size: var(--font-size-xs);
		padding: 1px var(--space-2);
		border-radius: var(--radius-sm);
		background: var(--color-surface-sunken);
		color: var(--color-text-tertiary);
		white-space: nowrap;
		flex-shrink: 0;
		line-height: 1.5;
	}

	.badge-default {
		background: var(--color-accent-subtle-bg);
		color: var(--color-accent);
	}

	.badge-deleted {
		color: var(--color-feedback-error-fg);
	}

	.model-meta {
		display: flex;
		align-items: center;
		gap: var(--space-2);
		flex-wrap: wrap;
	}

	.model-base-id {
		font-size: var(--font-size-xs);
		color: var(--color-text-tertiary);
		font-family: var(--font-mono);
		white-space: nowrap;
		overflow: hidden;
		text-overflow: ellipsis;
	}

	.model-desc {
		font-size: var(--font-size-xs);
		color: var(--color-text-secondary);
		margin: 0;
		line-height: 1.4;
	}

	/* --- Capability pills --- */

	.capability-pills {
		display: flex;
		flex-wrap: wrap;
		gap: var(--space-1);
	}

	.capability-pill {
		font-size: var(--font-size-xs);
		padding: 0 var(--space-1_5);
		border-radius: var(--radius-full);
		background: var(--color-surface-sunken);
		color: var(--color-text-secondary);
		line-height: 1.6;
	}

	/* --- Stats --- */

	.model-stats {
		display: flex;
		flex-wrap: wrap;
		gap: var(--space-3);
	}

	.stat {
		font-size: var(--font-size-xs);
		color: var(--color-text-tertiary);
	}

	/* --- Actions --- */

	.model-actions {
		display: flex;
		gap: var(--space-3);
		padding-top: var(--space-1);
	}

	.action-link {
		border: none;
		background: none;
		font-family: var(--font-sans);
		font-size: var(--font-size-xs);
		color: var(--color-accent);
		cursor: pointer;
		padding: 0;
	}

	.action-link:hover {
		text-decoration: underline;
	}

	.action-link:disabled {
		color: var(--color-text-disabled);
		cursor: default;
		text-decoration: none;
	}

	.action-link.destructive {
		color: var(--color-interactive-destructive);
	}

	.action-link:focus-visible {
		outline: 2px solid var(--color-border-focus);
		outline-offset: 2px;
	}

	/* --- Form overlay --- */

	.form-overlay {
		position: fixed;
		inset: 0;
		z-index: var(--z-modal);
		display: flex;
		align-items: center;
		justify-content: center;
		background: var(--color-overlay);
		padding: var(--space-4);
	}

	.form-card {
		background: var(--color-surface);
		border: 1px solid var(--color-border-subtle);
		border-radius: var(--radius-lg);
		padding: var(--space-5);
		width: 100%;
		max-width: 640px;
		max-height: 85vh;
		overflow-y: auto;
		box-shadow: var(--shadow-lg);
	}

	.form-title {
		font-size: var(--font-size-base);
		font-weight: var(--font-weight-semibold);
		color: var(--color-text-primary);
		margin: 0 0 var(--space-4);
	}

	.form-body {
		display: flex;
		flex-direction: column;
		gap: var(--space-3);
	}

	.form-row {
		display: flex;
		flex-direction: column;
		gap: var(--space-1);
	}

	.form-row-check {
		flex-direction: row;
		align-items: center;
		gap: var(--space-2);
	}

	.form-row-check .form-label {
		display: flex;
		align-items: center;
		gap: var(--space-2);
	}

	.form-row-pair {
		display: grid;
		grid-template-columns: 1fr 1fr;
		gap: var(--space-3);
	}

	.form-label {
		font-size: var(--font-size-xs);
		font-weight: var(--font-weight-medium);
		color: var(--color-text-secondary);
	}

	.form-input,
	.form-textarea {
		padding: var(--space-2) var(--space-3);
		border: 1px solid var(--color-border-default);
		border-radius: var(--radius-md);
		background: var(--color-surface-elevated);
		color: var(--color-text-primary);
		font-family: var(--font-sans);
		font-size: var(--font-size-sm);
	}

	.form-input:focus,
	.form-textarea:focus {
		outline: none;
		border-color: var(--color-border-focus);
		box-shadow: 0 0 0 1px var(--color-border-focus);
	}

	.form-input::placeholder,
	.form-textarea::placeholder {
		color: var(--color-text-disabled);
	}

	.form-input-mono,
	.form-textarea-mono {
		font-family: var(--font-mono);
	}

	.form-textarea {
		resize: vertical;
		min-height: 4rem;
	}

	.form-hint {
		font-size: var(--font-size-xs);
		color: var(--color-text-disabled);
	}

	.form-error {
		font-size: var(--font-size-xs);
		color: var(--color-feedback-error-fg);
	}

	.form-actions {
		display: flex;
		justify-content: flex-end;
		gap: var(--space-2);
		padding-top: var(--space-2);
	}

	/* --- Collapsible form groups --- */

	.form-group {
		border-top: 1px solid var(--color-border-subtle);
		padding-top: var(--space-2);
		display: flex;
		flex-direction: column;
		gap: var(--space-3);
	}

	.form-group-toggle {
		display: flex;
		align-items: center;
		justify-content: space-between;
		width: 100%;
		border: none;
		background: none;
		cursor: pointer;
		padding: var(--space-0_5) 0;
		text-align: left;
	}

	.form-group-toggle:hover .form-group-label {
		color: var(--color-text-secondary);
	}

	.form-group-toggle:focus-visible {
		outline: 2px solid var(--color-border-focus);
		outline-offset: 2px;
		border-radius: var(--radius-sm);
	}

	.form-group-label {
		font-size: var(--font-size-xs);
		font-weight: var(--font-weight-semibold);
		color: var(--color-text-tertiary);
		text-transform: uppercase;
		letter-spacing: 0.05em;
		transition: color var(--duration-fast) var(--ease-out);
	}

	.form-chevron {
		color: var(--color-text-tertiary);
		transition: transform var(--duration-fast) var(--ease-out);
		flex-shrink: 0;
	}

	.form-chevron.expanded {
		transform: rotate(180deg);
	}

	.form-group-fields {
		display: flex;
		flex-direction: column;
		gap: var(--space-3);
	}

	/* --- Capability grid (form) --- */

	.cap-grid-header {
		display: flex;
		justify-content: flex-end;
		gap: var(--space-3);
	}

	.cap-action {
		border: none;
		background: none;
		font-family: var(--font-sans);
		font-size: var(--font-size-xs);
		color: var(--color-accent);
		cursor: pointer;
		padding: 0;
	}

	.cap-action:hover {
		text-decoration: underline;
	}

	.cap-action:focus-visible {
		outline: 2px solid var(--color-border-focus);
		outline-offset: 2px;
	}

	.capability-grid {
		display: flex;
		flex-wrap: wrap;
		gap: var(--space-1_5);
	}

	.cap-toggle {
		border: 1px solid var(--color-border-default);
		border-radius: var(--radius-full);
		padding: var(--space-0_5) var(--space-2_5);
		font-size: var(--font-size-xs);
		font-family: var(--font-sans);
		background: var(--color-surface);
		color: var(--color-text-secondary);
		cursor: pointer;
		transition:
			background-color var(--duration-fast) var(--ease-out),
			border-color var(--duration-fast) var(--ease-out),
			color var(--duration-fast) var(--ease-out);
	}

	.cap-toggle:hover {
		border-color: var(--color-accent);
		color: var(--color-accent);
	}

	.cap-toggle.cap-active {
		background: var(--color-accent-subtle-bg);
		border-color: var(--color-accent);
		color: var(--color-accent);
	}

	.cap-toggle:focus-visible {
		outline: 2px solid var(--color-border-focus);
		outline-offset: 2px;
	}

	@media (prefers-reduced-motion: reduce) {
		.model-card,
		.form-chevron,
		.form-group-label,
		.cap-toggle {
			transition: none;
		}
	}
</style>
