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
	import Description from './Description.svelte';
	import RowActions from './RowActions.svelte';
	import { ModelSource } from './model-source.svelte.ts';
	import ModelBrowser from '#lib/components/admin/ModelBrowser.svelte';
	import CapacityPreview from '#lib/components/admin/CapacityPreview.svelte';
	import { bindingLabel, connectionLabel } from '#lib/admin/connection-name.ts';
	import Reassign from './Reassign.svelte';

	import { registerDraft } from '#lib/admin/drafts.ts';
	let baseline = $state('');
	function snapshot() {
		return JSON.stringify([draft, [...formCapabilities].sort(), source?.inherit ?? false]);
	}
	const protect = registerDraft(
		() => showForm && baseline !== snapshot(),
		handleSave,
		() => saving
	);
	function dismiss() {
		void protect(closeForm);
	}

	import type { AdminCatalogs } from '#lib/admin/catalogs.ts';
	import { modalOverlay } from '#lib/components/modal-focus.ts';
	import { onMount } from 'svelte';
	import { authService } from '#lib/auth/service.svelte.ts';
	import { groupApi } from '#lib/admin/groupApi.ts';
	import { HttpError } from '#lib/api/types.ts';
	import { toast } from 'svelte-sonner';
	import { adminApi } from '#lib/admin/api.ts';
	import type { AdminModelResponse, ModelVisibility, ModelOrigin } from '#lib/admin/types.ts';
	import {
		modelDraft,
		groupIds,
		parseCapabilities,
		isValidJsonOrEmpty,
		buildCreateRequest,
		buildUpdateRequest
	} from './model-draft';
	import { SvelteSet } from 'svelte/reactivity';
	import Spinner from '../Spinner.svelte';
	import Button from '../Button.svelte';
	import ConfirmDialog from '../ConfirmDialog.svelte';

	let { catalogs }: { catalogs: AdminCatalogs } = $props();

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

	const models = $derived(catalogs.models.items);
	const providers = $derived(catalogs.providers.items);
	const loading = $derived(catalogs.models.loading);
	const error = $derived(catalogs.models.error);
	let showForm = $state(false);
	let editingId = $state<string | null>(null);
	let saving = $state(false);

	let search = $state('');
	let showDeleted = $state(false);

	let draft = $state(modelDraft());
	let source = $state<ModelSource>();
	const formCapabilities = new SvelteSet<string>();
	const selectedProvider = $derived(
		providers.find((p) => String(p.connectionIndex) === draft.providerConnectionId)
	);
	const options = $derived(providers[0]?.protocolOptions ?? []);
	const settings = $derived(
		options.filter((o) => selectedProvider && o.protocols.includes(selectedProvider.providerType))
	);
	const legacy = $derived(draft.originalCapabilities?.trimStart().startsWith('{'));
	const incompatible = $derived(
		options.filter((o) => selectedProvider && formCapabilities.has(o.flag) && !settings.includes(o))
	);
	const unknown = $derived(
		[...formCapabilities].filter(
			(flag) => !ALL_CAPABILITIES.includes(flag) && !options.some((o) => o.flag === flag)
		)
	);
	function restoreProtocol() {
		for (const option of options) formCapabilities.delete(option.flag);
	}

	let expandedGroups = new SvelteSet<string>(['capabilities']);

	let deleteTargetId = $state<string | null>(null);
	let deleteTargetName = $state('');
	let permittedUser = $state<string>();
	const canSetDefault = $derived(
		!!permittedUser &&
			authService.user?.id === permittedUser &&
			(authService.user.role === 'ADMIN' || authService.user.role === 'SYSTEM_ADMIN')
	);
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

	let builtins = $state<import('#lib/admin/api.ts').PromptDefaults>();
	onMount(() => {
		void adminApi
			.promptDefaults?.()
			.then((v) => (builtins = v))
			.catch(() => toast.error('Cannot load prompt defaults'));
		void groupApi
			.getEffectivePerms('me')
			.then(({ userId, permissions }) => {
				if (catalogs.valid() && permissions.includes('WRITE_MODELS')) permittedUser = userId;
			})
			.catch(() => {
				permittedUser = undefined;
			});
		void catalogs.models.ensure();
		void catalogs.providers.ensure();
	});

	const missingProvider = $derived(
		Boolean(draft.providerConnectionId) &&
			!providers.some((p) => p.enabled && String(p.connectionIndex) === draft.providerConnectionId)
	);

	function openAdd() {
		draft = modelDraft();
		source = new ModelSource(draft);
		formCapabilities.clear();
		editingId = null;
		expandedGroups.clear();
		expandedGroups.add('capabilities');
		expandedGroups.add('provider');
		baseline = snapshot();
		showForm = true;
	}

	function openEdit(model: AdminModelResponse) {
		editingId = model.id;
		draft = modelDraft(model);
		source = new ModelSource(draft, true);
		formCapabilities.clear();
		for (const cap of parseCapabilities(model.capabilities)) formCapabilities.add(cap);

		expandedGroups.clear();
		expandedGroups.add('capabilities');
		if (model.providerConnectionId) expandedGroups.add('provider');
		expandedGroups.add('access');
		if (model.pricingInputPerM != null || model.pricingOutputPerM != null || model.costTier)
			expandedGroups.add('pricing');
		expandedGroups.add('display');
		if (
			model.promptProfile ||
			model.customSystemPrompt ||
			model.parameterOverrides ||
			model.longDescription ||
			model.tags ||
			model.metadata
		)
			expandedGroups.add('advanced');

		baseline = snapshot();
		showForm = true;
	}

	function closeForm() {
		baseline = '';
		showForm = false;
		editingId = null;
	}

	const paramsJsonError = $derived(
		draft.parameterOverrides.trim() && !isValidJsonOrEmpty(draft.parameterOverrides)
			? 'Invalid JSON'
			: ''
	);
	const metadataJsonError = $derived(
		draft.metadata.trim() && !isValidJsonOrEmpty(draft.metadata) ? 'Invalid JSON' : ''
	);

	$effect(() => {
		if (draft.visibility === 'GROUP_RESTRICTED') void catalogs.groups.ensure();
	});
	function validTokenLimit(value: string) {
		const text = value.trim();
		return (
			!text ||
			(/^\d+$/.test(text) &&
				Number.isSafeInteger(Number(text)) &&
				Number(text) > 0 &&
				Number(text) <= 2147483647)
		);
	}
	const canSave = $derived(
		source?.ready &&
			!incompatible.length &&
			validTokenLimit(draft.contextWindow) &&
			validTokenLimit(draft.maxOutputTokens) &&
			[draft.pricingInputPerM, draft.pricingOutputPerM].every(
				(raw) => !raw.trim() || (/^\d+(?:\.\d+)?$/.test(raw.trim()) && Number.isFinite(Number(raw)))
			) &&
			draft.displayName.trim().length > 0 &&
			draft.baseModelId.trim().length > 0 &&
			!paramsJsonError &&
			!metadataJsonError
	);

	async function handleSave() {
		if (!canSave || saving) return;
		saving = true;
		try {
			if (editingId) {
				const updated = await adminApi.updateModel(
					editingId,
					buildUpdateRequest(draft, formCapabilities)
				);
				if (!catalogs.valid()) return;
				catalogs.saveModel(updated);
				toast.success('Model updated');
			} else {
				const created = await adminApi.createModel(buildCreateRequest(draft, formCapabilities));
				if (!catalogs.valid()) return;
				catalogs.saveModel(created);
				toast.success('Model created');
			}
			closeForm();
		} catch (err) {
			if (!catalogs.valid()) return;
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
			if (!catalogs.valid()) return;
			catalogs.deleteModel(id);
			toast.success('Model deleted');
		} catch (err) {
			if (!catalogs.valid()) return;
			toast.error(err instanceof Error ? err.message : 'Failed to delete model');
		}
	}

	async function handleSetDefault(model: AdminModelResponse) {
		if (!canSetDefault || settingDefaultId) return;
		settingDefaultId = model.id;
		try {
			const updated = await adminApi.setDefaultModel(model.id);
			if (!catalogs.valid()) return;
			catalogs.saveModel(updated);
			toast.success(`${model.displayName} set as default`);
		} catch (err) {
			if (!catalogs.valid()) return;
			if (err instanceof HttpError && err.status === 403) permittedUser = undefined;
			toast.error(err instanceof Error ? err.message : 'Failed to set default model');
		} finally {
			settingDefaultId = null;
		}
	}

	async function handleTogglePin(model: AdminModelResponse) {
		try {
			const updated = await adminApi.updateModel(model.id, { pinned: !model.pinned });
			if (!catalogs.valid()) return;
			catalogs.saveModel(updated);
		} catch (err) {
			if (!catalogs.valid()) return;
			toast.error(err instanceof Error ? err.message : 'Failed to update model');
		}
	}

	async function handleToggleLock(model: AdminModelResponse) {
		try {
			const updated = await adminApi.updateModel(model.id, { locked: !model.locked });
			if (!catalogs.valid()) return;
			catalogs.saveModel(updated);
		} catch (err) {
			if (!catalogs.valid()) return;
			toast.error(err instanceof Error ? err.message : 'Failed to update model');
		}
	}

	async function handleRestore(model: AdminModelResponse) {
		try {
			const updated = await adminApi.restoreModel(model.id);
			if (!catalogs.valid()) return;
			catalogs.saveModel(updated);
			toast.success(`${model.displayName} restored`);
		} catch (err) {
			if (!catalogs.valid()) return;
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
		return parseCapabilities(raw).map(
			(s) => CAPABILITY_LABELS[s] ?? options.find((o) => o.flag === s)?.label ?? s
		);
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
			<Button variant="secondary" size="sm" onclick={() => catalogs.models.load()}>Retry</Button>
		</div>
	{:else}
		<div class="section-toolbar">
			<div class="toolbar-left">
				<input
					type="search"
					aria-label="Search models"
					class="search-input"
					placeholder="Search by name or base model…"
					bind:value={search}
				/>
				<span class="model-count"
					>{displayModels.length} model{displayModels.length !== 1 ? 's' : ''}</span
				>
				<label class="filter-toggle">
					<input type="checkbox" bind:checked={showDeleted} />
					<span>Deleted</span>
				</label>
			</div>

			<Button variant="primary" size="sm" onclick={openAdd}>Add model</Button>
		</div>

		{#if displayModels.length === 0}
			<p class="empty-text">
				{models.length === 0 ? 'No models configured yet.' : 'No models match the current filter.'}
			</p>
		{:else}
			<div class="model-list catalog-list">
				{#each displayModels as model (model.id)}
					{@const capabilities = getCapabilityLabels(model.capabilities)}
					{@const hasStats =
						model.contextWindow != null ||
						model.maxOutputTokens != null ||
						(model.pricingInputPerM != null && model.pricingOutputPerM != null) ||
						!!model.costTier}
					<div class="model-card catalog-row" class:model-deleted={model.deleted}>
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
							<span class="model-base-id"
								>{model.baseModelId} · {bindingLabel(model.providerConnectionId, providers)}</span
							>
							{#if model.deleted && model.providerConnectionId}<details>
									<summary>Change connection</summary><Reassign {model} {catalogs} />
								</details>{/if}
							<span class="badge badge-origin">{ORIGIN_LABELS[model.origin]}</span>
							{#if model.deleted}
								<span class="badge badge-deleted">Deleted</span>
							{/if}
						</div>

						{#if model.shortDescription}
							<p class="model-desc"><Description text={model.shortDescription} /></p>
						{/if}

						{#if capabilities.length > 0 || hasStats}
							<div class="model-details">
								{#if capabilities.length > 0}
									<div class="capability-pills">
										{#each capabilities as cap (cap)}
											<span class="capability-pill">{cap}</span>
										{/each}
									</div>
								{/if}

								{#if hasStats}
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
							</div>{/if}
						<div class="model-actions catalog-actions">
							{#if !model.deleted}<RowActions edit={() => openEdit(model)}>
									{#if canSetDefault && !model.defaultModel && !model.deleted}
										<button
											type="button"
											class="action-link"
											onclick={() => handleSetDefault(model)}
											disabled={settingDefaultId !== null}
										>
											{settingDefaultId === model.id ? 'Setting\u2026' : 'Set default'}
										</button>
									{/if}
									{#if !model.deleted}
										<button
											type="button"
											class="action-link"
											onclick={() => handleTogglePin(model)}
										>
											{model.pinned ? 'Unpin' : 'Pin'}
										</button>
										<button
											type="button"
											class="action-link"
											onclick={() => handleToggleLock(model)}
										>
											{model.locked ? 'Unlock' : 'Lock'}
										</button>
									{/if}

									<button
										type="button"
										class="action-link destructive"
										disabled={model.defaultModel && !canSetDefault}
										onclick={() => confirmDelete(model)}>Delete</button
									>
								</RowActions>{:else}
								<button type="button" class="action-link" onclick={() => handleRestore(model)}
									>Restore</button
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
				use:modalOverlay={dismiss}
			>
				<div class="form-card">
					<h3 class="form-title">{editingId ? 'Edit model' : 'Add model'}</h3>
					<form
						onsubmit={(e) => {
							e.preventDefault();
							handleSave();
						}}
						inert={saving}
						class="form-body"
						novalidate
					>
						<div class="form-row">
							<label class="form-label" for="m-name">Display name *</label>
							<input
								id="m-name"
								type="text"
								class="form-input"
								oninput={(event) => {
									if (source) {
										source.name = event.currentTarget.value.trim() ? 'Custom' : 'Detected';
									}
								}}
								bind:value={draft.displayName}
								required
							/>
						</div>
						<div class="form-row">
							<label class="form-label" for="m-base">Base model ID *</label>
							<input
								id="m-base"
								type="text"
								class="form-input form-input-mono"
								oninput={() => {
									if (source) {
										source.editId();
									}
								}}
								bind:value={draft.baseModelId}
								placeholder="gpt-4o, claude-sonnet-4-6, etc."
								required
							/>
						</div>
						<div class="form-row">
							<label class="form-label" for="m-desc">Short description</label>
							<input
								id="m-desc"
								type="text"
								class="form-input"
								bind:value={draft.shortDescription}
							/>
						</div>
						<div class="form-row">
							<label class="form-label" for="m-icon">Icon badge (metadata only)</label>
							<input
								id="m-icon"
								type="text"
								class="form-input"
								bind:value={draft.iconBadge}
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
									{#if legacy}
										<span class="form-hint"
											>This registration uses a legacy configuration. Its capability data will be
											preserved.</span
										>
									{:else}
										{#if unknown.length}<span class="form-hint"
												>Unrecognized options are preserved without enabling features.</span
											>{/if}
										<div class="cap-grid-header">
											<button
												type="button"
												class="cap-action"
												onclick={() => {
													ALL_CAPABILITIES.forEach((c) => formCapabilities.add(c));
												}}>Select all</button
											>
											<button
												type="button"
												class="cap-action"
												onclick={() => {
													formCapabilities.clear();
												}}>Clear</button
											>
										</div>
										<div class="capability-grid">
											{#each ALL_CAPABILITIES as cap (cap)}
												<button
													type="button"
													class="cap-toggle"
													aria-pressed={formCapabilities.has(cap)}
													class:cap-active={formCapabilities.has(cap)}
													onclick={() => toggleCapability(cap)}
												>
													{CAPABILITY_LABELS[cap]}
												</button>
											{/each}
										</div>
									{/if}
									<div class="form-row-pair">
										<div class="form-row">
											<label class="form-label" for="m-ctx">Context window</label>
											<input
												id="m-ctx"
												type="text"
												inputmode="numeric"
												class="form-input"
												aria-invalid={!validTokenLimit(draft.contextWindow)}
												oninput={() => {
													if (source) {
														source.window = 'Custom';
														source.inherit = false;
													}
												}}
												bind:value={draft.contextWindow}
												placeholder="Enter tokens"
											/>
											{#if !validTokenLimit(draft.contextWindow)}<span class="form-error"
													>Enter a positive whole number.</span
												>{/if}
											<span class="form-hint"
												>Total tokens for input and generation. The server context budget can lower
												this window.</span
											>
										</div>
										<div class="form-row">
											<label class="form-label" for="m-out">Max output tokens</label>
											<input
												id="m-out"
												type="text"
												inputmode="numeric"
												class="form-input"
												aria-invalid={!validTokenLimit(draft.maxOutputTokens)}
												oninput={() => {
													if (source) {
														source.output = 'Custom';
													}
												}}
												bind:value={draft.maxOutputTokens}
												placeholder="Provider ceiling"
											/>
											{#if !validTokenLimit(draft.maxOutputTokens)}<span class="form-error"
													>Enter a positive whole number.</span
												>{/if}
											<span class="form-hint"
												>Provider ceiling per call, including reasoning on supported routes. Leave
												blank if unknown. The automatic budget can be lower.</span
											>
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
										{#if catalogs.providers.error}
											<p role="alert">{catalogs.providers.error}</p>
											<Button
												variant="secondary"
												size="sm"
												type="button"
												onclick={() => catalogs.providers.load()}>Retry</Button
											>
										{:else if catalogs.providers.loading}
											<Spinner size="sm" />
										{:else if missingProvider}
											<p role="alert">The assigned connection is disabled or missing.</p>
										{/if}
										<select
											disabled={!catalogs.providers.loaded}
											id="m-provider"
											class="form-input"
											onchange={() => source?.changeConnection()}
											bind:value={draft.providerConnectionId}
										>
											<option value="">None (use default routing)</option>
											{#if missingProvider}<option disabled value={draft.providerConnectionId}
													>{bindingLabel(draft.providerConnectionId, providers)}</option
												>{/if}
											{#each providers.filter((p) => p.enabled) as p (p.connectionIndex)}
												<option value={String(p.connectionIndex)}>
													{connectionLabel(p, providers)}
												</option>
											{/each}
										</select>
										{#if selectedProvider?.enabled}{#key selectedProvider.connectionIndex}
												<ModelBrowser
													index={selectedProvider.connectionIndex}
													local={selectedProvider.providerType === 'LOCAL'}
													selected={draft.baseModelId}
													oninvalidate={() => source?.invalidateDiscovery()}
													onpick={(id, name) => source?.pick(id, name)}
													onlimit={(v, kind) => source?.setLimit(v, kind)}
												/>
											{/key}{/if}
										{#if source}<CapacityPreview
												{source}
												context={draft.contextWindow}
												output={draft.maxOutputTokens}
											/>{/if}
										{#if !legacy}
											{#if editingId}
												<span class="form-hint"
													>Upgrading? Model names no longer select request options. Review the
													instruction role, token limit and sampling before using an existing
													registration.</span
												>
											{/if}
											{#if incompatible.length}
												<div class="form-error" role="alert">
													Unsupported on this connection. Remove before switching or return to the
													previous connection.
													{#each incompatible as o (o.flag)}<button
															type="button"
															class="cap-action"
															onclick={() => formCapabilities.delete(o.flag)}
															>Remove {o.label}</button
														>{/each}
												</div>
											{/if}
											{#if selectedProvider && settings.length}
												<details class="protocol-settings">
													<summary>Advanced request options</summary>
													<p class="form-hint">
														Leave optional overrides off unless the model supports them. Unsupported
														fields can cause a request to fail.
													</p>
													{#each [false, true] as compat (compat)}
														{@const group = settings.filter((o) => o.compatibility === compat)}
														{#if group.length}
															<strong class="form-label"
																>{compat ? 'Compatibility' : 'Protocol'}</strong
															>
															{#each group as option (option.flag)}
																<label class="protocol-option">
																	<input
																		type="checkbox"
																		checked={formCapabilities.has(option.flag)}
																		onchange={() => toggleCapability(option.flag)}
																	/>
																	<span>{option.label}<small>{option.hint}</small></span></label
																>
															{/each}
														{/if}
													{/each}
													<button type="button" class="cap-action" onclick={restoreProtocol}
														>Restore recommended options</button
													>
												</details>
											{:else if !selectedProvider}
												<span class="form-hint"
													>Choose a connection to review protocol options. Default routing retains
													existing overrides.</span
												>
											{/if}
										{/if}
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
										<select id="m-vis" class="form-input" bind:value={draft.visibility}>
											<option value="TENANT_WIDE">Organization-wide</option>
											<option value="PRIVATE">Private</option>
											<option value="GROUP_RESTRICTED">Group restricted</option>
											<option value="OPERATOR_ONLY">Operators only</option>
										</select>
									</div>
									{#if draft.visibility === 'GROUP_RESTRICTED'}
										<div class="form-row">
											<fieldset>
												<legend>Access groups</legend>
												{#each catalogs.groups.items as group (group.id)}
													<label
														><input
															type="checkbox"
															checked={groupIds(draft.accessGroupIds).includes(group.id)}
															onchange={(event) => {
																const ids = groupIds(draft.accessGroupIds);
																draft.accessGroupIds = JSON.stringify(
																	event.currentTarget.checked
																		? [...ids, group.id]
																		: ids.filter((id) => id !== group.id)
																);
															}}
														/>{group.name}</label
													>
												{:else}
													<span class="form-hint"
														>{catalogs.groups.error ||
															(catalogs.groups.loading
																? 'Loading groups…'
																: 'No groups available')}</span
													>
												{/each}
											</fieldset>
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
								<span class="form-group-label">Pricing (reference only)</span>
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
												bind:value={draft.pricingInputPerM}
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
												bind:value={draft.pricingOutputPerM}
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
											bind:value={draft.costTier}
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
												<input type="checkbox" bind:checked={draft.pinned} />
												Pinned to top of model list
											</label>
										</div>
										<div class="form-row form-row-check">
											<label class="form-label">
												<input type="checkbox" bind:checked={draft.locked} />
												Locked (only administrators can edit)
											</label>
										</div>
										<div class="form-row">
											<label class="form-label" for="m-order">Display order</label>
											<input
												id="m-order"
												type="text"
												inputmode="numeric"
												class="form-input"
												bind:value={draft.displayOrder}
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
										<label class="form-label" for="m-profile">Model profile</label>
										<select
											class="form-select"
											id="m-profile"
											value={draft.promptProfile}
											onchange={(e) => {
												draft.promptProfile = e.currentTarget.value;
												draft.customSystemPrompt = '';
											}}
										>
											<option value="">Custom / inherit</option>
											{#each builtins?.profiles ?? [] as profile (profile.id)}<option
													value={profile.id}>{profile.label}</option
												>{/each}
										</select>
										<p class="form-hint">
											{draft.promptProfile
												? 'Built-in · editing creates a custom copy'
												: draft.customSystemPrompt
													? 'Custom · select a profile to restore it'
													: 'No model-specific instructions'}
										</p>
										<label class="form-label" for="m-sys">Custom system prompt</label>
										<textarea
											id="m-sys"
											class="form-textarea"
											value={builtins?.profiles.find((p) => p.id === draft.promptProfile)?.text ??
												draft.customSystemPrompt}
											oninput={(e) => {
												draft.promptProfile = '';
												draft.customSystemPrompt = e.currentTarget.value;
											}}
											rows={3}></textarea>
									</div>
									<div class="form-row">
										<label class="form-label" for="m-params"
											>Legacy parameters (metadata only)</label
										><span class="form-hint"
											>Stored as metadata. These values are not applied during generation.</span
										>
										<textarea
											id="m-params"
											class="form-textarea form-textarea-mono"
											bind:value={draft.parameterOverrides}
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
											bind:value={draft.longDescription}
											rows={3}></textarea>
									</div>
									<div class="form-row">
										<label class="form-label" for="m-tags">Tags (metadata only)</label>
										<input
											id="m-tags"
											type="text"
											class="form-input form-input-mono"
											bind:value={draft.tags}
											placeholder="production, fast"
										/>
										<span class="form-hint">JSON array</span>
									</div>
									<div class="form-row">
										<label class="form-label" for="m-meta">Metadata</label>
										<textarea
											id="m-meta"
											class="form-textarea form-textarea-mono"
											bind:value={draft.metadata}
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
							<Button variant="secondary" size="sm" type="button" onclick={dismiss}>Cancel</Button>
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
		overflow-wrap: anywhere;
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
		overflow-wrap: anywhere;
	}

	.model-desc {
		font-size: var(--font-size-xs);
		color: var(--color-text-secondary);
		margin: 0;
		line-height: 1.4;
	}

	.model-details {
		display: flex;
		align-items: center;
		gap: var(--space-1) var(--space-3);
		flex-wrap: wrap;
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
		scroll-padding-block: var(--space-4) 5rem;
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
		overflow-wrap: anywhere;
		line-height: 1.5;
		font-size: var(--font-size-xs);
		color: var(--color-text-secondary);
	}

	.form-error {
		font-size: var(--font-size-xs);
		color: var(--color-feedback-error-fg);
	}

	.form-actions {
		position: sticky;
		bottom: calc(-1 * var(--space-5));
		margin: 0 calc(-1 * var(--space-5)) calc(-1 * var(--space-5));
		padding: var(--space-3) var(--space-5);
		background: var(--color-surface);
		border-top: 1px solid var(--color-border-subtle);
		z-index: 1;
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

	.protocol-settings {
		font-size: var(--font-size-sm);
		margin-top: var(--space-2);
	}
	.protocol-settings summary {
		cursor: pointer;
	}
	.protocol-settings strong {
		display: block;
		margin-top: var(--space-3);
	}
	.protocol-option {
		display: flex;
		align-items: flex-start;
		gap: var(--space-2);
		margin-block: var(--space-2);
		cursor: pointer;
	}
	.protocol-option small {
		display: block;
		color: var(--color-text-secondary);
		font-size: var(--font-size-xs);
		line-height: 1.5;
	}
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
