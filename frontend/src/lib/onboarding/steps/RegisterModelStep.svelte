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
	import { connectionLabel } from '#lib/admin/connection-name.ts';
	import { onMount } from 'svelte';
	import { toast } from 'svelte-sonner';
	import { adminApi } from '#lib/admin/api.ts';
	import type { AdminCreateModelRequest, ProviderConnectionResponse } from '#lib/admin/types.ts';
	import { HttpError } from '#lib/api/types.ts';
	import { modelStore } from '#lib/model/store.svelte.ts';
	import Button from '#lib/components/Button.svelte';
	import Spinner from '#lib/components/Spinner.svelte';

	let { oncontinue }: { oncontinue: () => void } = $props();

	import ModelBrowser from '#lib/components/admin/ModelBrowser.svelte';
	import CapacityPreview from '#lib/components/admin/CapacityPreview.svelte';
	import { ModelSource } from '#lib/components/admin/model-source.svelte.ts';
	const draft = $state({
		contextWindow: '',
		maxOutputTokens: '',
		displayName: '',
		baseModelId: ''
	});
	const source = new ModelSource(draft);
	function valid(raw: string) {
		return !raw || (/^[1-9][0-9]*$/.test(raw) && Number(raw) <= 2147483647);
	}
	let providers: ProviderConnectionResponse[] = $state([]);
	let isLoadingProviders = $state(true);
	let selectedProviderIndex: number | null = $state(null);

	let isSaving = $state(false);
	let error = $state('');

	const currentProvider = $derived(
		providers.find((p) => p.connectionIndex === selectedProviderIndex) ?? null
	);
	const canSave = $derived(
		source.ready &&
			valid(draft.contextWindow) &&
			valid(draft.maxOutputTokens) &&
			draft.displayName.trim().length > 0 &&
			draft.baseModelId.trim().length > 0 &&
			selectedProviderIndex !== null &&
			!isSaving
	);

	let current = false;
	onMount(() => {
		current = true;
		void loadProviders();
		return () => {
			current = false;
		};
	});
	async function loadProviders() {
		try {
			providers = (await adminApi.listLlmProviders()).filter((provider) => provider.enabled);
			if (!current) return;
			if (providers.length === 1) {
				selectedProviderIndex = providers[0].connectionIndex;
			}
		} catch {
			error = 'Could not load connections. Skip this step or go back to try again.';
			return;
		} finally {
			isLoadingProviders = false;
		}

		if (current && providers.length === 0) {
			toast.info('No AI provider configured. You can set this up later in Settings \u2192 Admin.');
			oncontinue();
		}
	}

	async function handleSave() {
		if (!canSave) return;
		isSaving = true;
		error = '';

		const req: AdminCreateModelRequest = {
			displayName: draft.displayName.trim(),
			baseModelId: draft.baseModelId.trim(),
			providerConnectionId: String(selectedProviderIndex),
			contextWindow: draft.contextWindow ? Number(draft.contextWindow) : undefined,
			maxOutputTokens: draft.maxOutputTokens ? Number(draft.maxOutputTokens) : undefined,
			visibility: 'TENANT_WIDE',
			promptProfile: 'GENERAL',
			capabilities: 'TEXT_INPUT,TEXT_OUTPUT,STREAMING'
		};

		try {
			await adminApi.createModel(req);
			await modelStore.refreshModels();
			if (!current) return;
			toast.success('Model registered');
			oncontinue();
		} catch (err) {
			if (err instanceof HttpError) {
				error = err.body.message || 'Failed to register model.';
			} else {
				error = 'Unable to connect to the server.';
			}
		} finally {
			isSaving = false;
		}
	}

	function handleSkip() {
		toast.info('You can register models later in Settings \u2192 Admin.');
		oncontinue();
	}
</script>

<div class="model-step">
	<h2 id="onboarding-title" class="step-title">Register your first model</h2>
	<p class="step-description">Add an AI model from a connected provider.</p>

	{#if isLoadingProviders}
		<div class="loading-area">
			<Spinner size="sm" />
		</div>
	{:else}
		{#if providers.length > 1}
			<div class="form-field">
				<label for="onb-provider" class="field-label">Provider</label>
				<select
					id="onb-provider"
					class="field-select"
					onchange={() => source.changeConnection()}
					bind:value={selectedProviderIndex}
					disabled={isSaving}
				>
					<option value={null}>Select a provider</option>
					{#each providers as prov (prov.connectionIndex)}
						<option value={prov.connectionIndex}>
							{connectionLabel(prov, providers)}
						</option>
					{/each}
				</select>
			</div>
		{/if}

		{#if currentProvider}{#key currentProvider.connectionIndex}
				<ModelBrowser
					index={currentProvider.connectionIndex}
					local={currentProvider.providerType === 'LOCAL'}
					selected={draft.baseModelId}
					oninvalidate={() => source.invalidateDiscovery()}
					onpick={(id, name) => source.pick(id, name)}
					onlimit={(v, kind) => source.setLimit(v, kind)}
				/>
			{/key}{/if}

		<div class="form-field">
			<label for="onb-display-name" class="field-label">Display name</label>
			<input
				id="onb-display-name"
				type="text"
				class="field-input"
				placeholder="Technical Writing"
				oninput={(event) => {
					if (source) {
						source.name = event.currentTarget.value.trim() ? 'Custom' : 'Detected';
					}
				}}
				bind:value={draft.displayName}
				disabled={isSaving}
			/>
		</div>

		<div class="form-field">
			<label for="onb-model-id" class="field-label">Model ID</label>
			<input
				id="onb-model-id"
				type="text"
				class="field-input"
				placeholder="Enter model ID manually"
				oninput={() => {
					if (source) {
						source.editId();
					}
				}}
				bind:value={draft.baseModelId}
				disabled={isSaving}
			/>
			<span class="field-hint">The identifier your provider uses for this model.</span>
			<label class="field-label"
				>Context window<input
					class="field-input"
					inputmode="numeric"
					placeholder="Enter tokens"
					oninput={() => {
						if (source) {
							source.window = 'Custom';
							source.inherit = false;
						}
					}}
					bind:value={draft.contextWindow}
					aria-invalid={!valid(draft.contextWindow)}
				/></label
			>
			<label class="field-label"
				>Maximum output<input
					class="field-input"
					inputmode="numeric"
					placeholder="Provider ceiling, if known"
					oninput={() => {
						if (source) {
							source.output = 'Custom';
						}
					}}
					bind:value={draft.maxOutputTokens}
					aria-invalid={!valid(draft.maxOutputTokens)}
				/></label
			>
			<CapacityPreview {source} context={draft.contextWindow} output={draft.maxOutputTokens} />
		</div>

		{#if error}
			<div class="form-error" role="alert">{error}</div>
		{/if}

		<div class="form-actions">
			<Button
				variant="primary"
				size="sm"
				loading={isSaving}
				disabled={!canSave}
				onclick={handleSave}
			>
				Register model
			</Button>
			<Button variant="secondary" size="sm" onclick={handleSkip}>Skip for now</Button>
		</div>
	{/if}
</div>

<style>
	.model-step {
		display: flex;
		flex-direction: column;
		gap: var(--space-2);
	}

	.step-title {
		font-size: var(--font-size-lg);
		font-weight: var(--font-weight-semibold);
		color: var(--color-text-primary);
		margin: 0;
	}

	.step-description {
		font-size: var(--font-size-sm);
		color: var(--color-text-tertiary);
		margin: 0;
	}

	.loading-area {
		display: flex;
		justify-content: center;
		padding: var(--space-6) 0;
	}

	.form-field {
		display: flex;
		flex-direction: column;
		gap: var(--space-1);
	}

	.field-label {
		font-size: var(--font-size-sm);
		font-weight: var(--font-weight-medium);
		color: var(--color-text-secondary);
	}

	.field-input,
	.field-select {
		height: var(--space-10);
		padding: 0 var(--space-3);
		border: 1px solid var(--color-border-default);
		border-radius: var(--radius-md);
		background: var(--color-surface);
		font-size: var(--font-size-sm);
		color: var(--color-text-primary);
		font-family: var(--font-sans);
	}

	.field-input:focus,
	.field-select:focus {
		outline: none;
		border-color: var(--color-border-focus);
		box-shadow: 0 0 0 1px var(--color-border-focus);
	}

	.field-hint {
		font-size: var(--font-size-xs);
		color: var(--color-text-tertiary);
	}

	.form-error {
		padding: var(--space-2_5) var(--space-3);
		border-radius: var(--radius-md);
		background-color: var(--color-feedback-error-bg);
		border: 1px solid var(--color-feedback-error-border);
		color: var(--color-feedback-error-fg);
		font-size: var(--font-size-sm);
	}

	.form-actions {
		display: flex;
		gap: var(--space-2);
		justify-content: center;
		margin-top: auto;
	}
</style>
