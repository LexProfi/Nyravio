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

	type ModelSuggestion = { id: string; label: string };

	const MODEL_SUGGESTIONS: Record<string, ModelSuggestion[]> = {
		OPENAI_COMPATIBLE: [
			{ id: 'gpt-4o', label: 'GPT-4o' },
			{ id: 'gpt-4o-mini', label: 'GPT-4o Mini' },
			{ id: 'o3-mini', label: 'o3-mini' }
		],
		ANTHROPIC: [
			{ id: 'claude-sonnet-4-6', label: 'Claude Sonnet 4.6' },
			{ id: 'claude-haiku-4-5-20251001', label: 'Claude Haiku 4.5' }
		],
		GOOGLE: [
			{ id: 'gemini-2.0-flash', label: 'Gemini 2.0 Flash' },
			{ id: 'gemini-2.5-pro-preview-05-06', label: 'Gemini 2.5 Pro' }
		],
		LOCAL: [
			{ id: 'llama3.1', label: 'Llama 3.1' },
			{ id: 'mistral', label: 'Mistral' }
		]
	};

	let providers: ProviderConnectionResponse[] = $state([]);
	let isLoadingProviders = $state(true);
	let selectedProviderIndex: number | null = $state(null);
	let displayName = $state('');
	let baseModelId = $state('');
	let isSaving = $state(false);
	let error = $state('');

	const currentProvider = $derived(
		providers.find((p) => p.connectionIndex === selectedProviderIndex) ?? null
	);
	const suggestions = $derived(
		currentProvider ? (MODEL_SUGGESTIONS[currentProvider.providerType] ?? []) : []
	);
	const canSave = $derived(
		displayName.trim().length > 0 &&
			baseModelId.trim().length > 0 &&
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

	function selectSuggestion(suggestion: ModelSuggestion) {
		baseModelId = suggestion.id;
		displayName = suggestion.label;
	}

	async function handleSave() {
		if (!canSave) return;
		isSaving = true;
		error = '';

		const req: AdminCreateModelRequest = {
			displayName: displayName.trim(),
			baseModelId: baseModelId.trim(),
			providerConnectionId: String(selectedProviderIndex),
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

		{#if suggestions.length > 0}
			<div class="suggestions">
				<span class="suggestions-label">Quick pick:</span>
				<div class="suggestion-chips">
					{#each suggestions as suggestion (suggestion.id)}
						<button
							class="suggestion-chip"
							class:active={baseModelId === suggestion.id}
							onclick={() => selectSuggestion(suggestion)}
							disabled={isSaving}
						>
							{suggestion.label}
						</button>
					{/each}
				</div>
			</div>
		{/if}

		<div class="form-field">
			<label for="onb-display-name" class="field-label">Display name</label>
			<input
				id="onb-display-name"
				type="text"
				class="field-input"
				placeholder="e.g. GPT-4o"
				bind:value={displayName}
				disabled={isSaving}
			/>
		</div>

		<div class="form-field">
			<label for="onb-model-id" class="field-label">Model ID</label>
			<input
				id="onb-model-id"
				type="text"
				class="field-input"
				placeholder="e.g. gpt-4o"
				bind:value={baseModelId}
				disabled={isSaving}
			/>
			<span class="field-hint">The identifier your provider uses for this model.</span>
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

	.suggestions {
		display: flex;
		flex-direction: column;
		gap: var(--space-2);
	}

	.suggestions-label {
		font-size: var(--font-size-xs);
		font-weight: var(--font-weight-medium);
		color: var(--color-text-tertiary);
	}

	.suggestion-chips {
		display: flex;
		flex-wrap: wrap;
		gap: var(--space-1_5);
	}

	.suggestion-chip {
		padding: var(--space-1) var(--space-3);
		border: 1px solid var(--color-border-subtle);
		border-radius: var(--radius-full);
		background: var(--color-surface);
		font-size: var(--font-size-xs);
		font-family: var(--font-sans);
		color: var(--color-text-secondary);
		cursor: pointer;
		transition:
			border-color var(--duration-fast) var(--ease-out),
			background-color var(--duration-fast) var(--ease-out);
	}

	.suggestion-chip:hover {
		border-color: var(--color-border-default);
		background: var(--color-state-hover-bg);
	}

	.suggestion-chip.active {
		border-color: var(--color-accent);
		background: var(--color-accent-subtle-bg);
		color: var(--color-accent-emphasis);
	}

	.suggestion-chip:focus-visible {
		outline: 2px solid var(--color-border-focus);
		outline-offset: 1px;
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

	@media (prefers-reduced-motion: reduce) {
		.suggestion-chip {
			transition: none;
		}
	}
</style>
