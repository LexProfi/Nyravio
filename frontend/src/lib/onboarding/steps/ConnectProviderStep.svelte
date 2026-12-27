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
	import ConnectionEvidence from '#lib/components/admin/ConnectionEvidence.svelte';
	import { toast } from 'svelte-sonner';
	import { modelStore } from '#lib/model/store.svelte.ts';
	import { onMount } from 'svelte';
	import { adminApi } from '#lib/admin/api.ts';
	import type {
		LlmProviderType,
		AuthStrategy,
		ProviderConnectionRequest,
		ProviderConnectionResponse,
		ConnectionTestResult
	} from '#lib/admin/types.ts';
	import { HttpError } from '#lib/api/types.ts';
	import Button from '#lib/components/Button.svelte';

	let { oncontinue }: { oncontinue: () => void } = $props();

	type ProviderOption = {
		type: LlmProviderType;
		label: string;
		description: string;
		baseUrl: string;
		needsKey: boolean;
		authStrategy: AuthStrategy;
	};

	const PROVIDERS: ProviderOption[] = [
		{
			type: 'OPENAI_COMPATIBLE',
			label: 'OpenAI',
			description: 'GPT-4o, o1, and compatible APIs',
			baseUrl: 'https://api.openai.com',
			needsKey: true,
			authStrategy: 'BEARER_TOKEN'
		},
		{
			type: 'ANTHROPIC',
			label: 'Anthropic',
			description: 'Claude models',
			baseUrl: 'https://api.anthropic.com',
			needsKey: true,
			authStrategy: 'CUSTOM_HEADER'
		},
		{
			type: 'GOOGLE',
			label: 'Google AI',
			description: 'Gemini models',
			baseUrl: 'https://generativelanguage.googleapis.com',
			needsKey: true,
			authStrategy: 'CUSTOM_HEADER'
		},
		{
			type: 'LOCAL',
			label: 'Local (Ollama)',
			description: 'Self-hosted models',
			baseUrl: 'http://localhost:11434',
			needsKey: false,
			authStrategy: 'NONE'
		}
	];

	let allowLiterals = $state(false);
	let managed = $state(false);
	onMount(() => {
		void adminApi
			.allowsNewLiterals()
			.then((value) => (allowLiterals = value))
			.catch(() => (error = 'Could not load the provider credential policy.'));
	});
	let selectedProvider: ProviderOption | null = $state(null);
	let baseUrl = $state('');
	let apiKey = $state('');
	let isSaving = $state(false);
	let isTesting = $state(false);
	let testResult: ConnectionTestResult | null = $state(null);
	let error = $state('');
	let savedProvider: ProviderConnectionResponse | null = $state(null);

	const canSave = $derived.by(() => {
		const sp = selectedProvider;
		if (!sp) return false;
		if (baseUrl.trim().length === 0) return false;
		if (sp.needsKey && !managed && (!allowLiterals || apiKey.trim().length === 0)) return false;
		return !isSaving;
	});

	function selectProvider(provider: ProviderOption) {
		selectedProvider = provider;
		managed = false;
		baseUrl = provider.baseUrl;
		apiKey = '';
		testResult = null;
		error = '';
		savedProvider = null;
	}

	async function handleSave() {
		if (!selectedProvider || !canSave) return;
		isSaving = true;
		error = '';
		testResult = null;

		const req: ProviderConnectionRequest = {
			providerType: selectedProvider.type,
			baseUrl: baseUrl.trim(),
			authStrategy: selectedProvider.authStrategy,
			enabled: true
		};
		if (selectedProvider.needsKey && managed) req.managedCredential = true;
		else if (selectedProvider.needsKey && allowLiterals && apiKey.trim()) {
			req.credential = apiKey.trim();
		}

		try {
			savedProvider = await adminApi.createLlmProvider(req);
			apiKey = '';
			await modelStore.refreshModels();
		} catch (err) {
			if (err instanceof HttpError) {
				error = err.body.message || 'Failed to save provider connection.';
			} else {
				error = 'Unable to connect to the server.';
			}
			isSaving = false;
			return;
		}
		isSaving = false;
	}

	async function handleTest() {
		if (!savedProvider) return;
		isTesting = true;
		testResult = null;
		error = '';

		try {
			const connection = savedProvider;
			const result = await adminApi.testLlmProvider(connection.connectionIndex);
			if (connection === savedProvider) testResult = result;
		} catch (err) {
			if (err instanceof HttpError) {
				error = 'Connection check failed. Verify the saved configuration.';
			} else {
				error = 'Unable to reach the server.';
			}
		} finally {
			isTesting = false;
		}
	}

	function handleContinue() {
		if (savedProvider) {
			toast.success('Provider settings saved');
		}
		oncontinue();
	}

	function handleSkip() {
		toast.info('You can configure AI providers later in Settings \u2192 Admin.');
		oncontinue();
	}
</script>

<div class="provider-step">
	<h2 id="onboarding-title" class="step-title">Connect an AI provider</h2>
	<p class="step-description">
		Choose a provider to power your AI conversations. You can add more later.
	</p>

	{#if !savedProvider}
		<div class="provider-grid" role="radiogroup" aria-label="AI provider options">
			{#each PROVIDERS as provider (provider.type)}
				<button
					class="provider-card"
					class:selected={selectedProvider?.type === provider.type}
					role="radio"
					disabled={isSaving}
					aria-checked={selectedProvider?.type === provider.type}
					onclick={() => selectProvider(provider)}
				>
					<span class="provider-label">{provider.label}</span>
					<span class="provider-desc">{provider.description}</span>
				</button>
			{/each}
		</div>

		{#if selectedProvider}
			<div class="provider-form">
				<div class="form-field">
					<label for="onb-base-url" class="field-label">Base URL</label>
					<input
						id="onb-base-url"
						type="url"
						class="field-input"
						bind:value={baseUrl}
						disabled={isSaving}
					/>
				</div>

				{#if selectedProvider.needsKey}
					<label
						><input type="checkbox" bind:checked={managed} /> Use operator-managed credential</label
					>
					{#if managed}<p>An operator binding must match this connection and endpoint.</p>
					{:else if !allowLiterals}<p>
							New keys are unavailable. Use an operator binding or configure this provider later.
						</p>
					{:else}
						<div class="form-field">
							<label for="onb-api-key" class="field-label">API key</label>
							<input
								id="onb-api-key"
								type="password"
								class="field-input"
								placeholder="sk-..."
								autocomplete="off"
								bind:value={apiKey}
								disabled={isSaving}
							/>
						</div>
					{/if}
				{/if}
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
						Save connection
					</Button>
					<Button variant="secondary" size="sm" onclick={handleSkip}>Skip for now</Button>
				</div>
			</div>
		{/if}
	{:else}
		<div class="test-section">
			<div class="saved-badge">
				<svg
					width="16"
					height="16"
					viewBox="0 0 24 24"
					fill="none"
					stroke="currentColor"
					stroke-width="2"
					stroke-linecap="round"
					stroke-linejoin="round"
					aria-hidden="true"
				>
					<path d="M20 6 9 17l-5-5" />
				</svg>
				<span>{selectedProvider?.label} settings saved</span>
			</div>

			{#if testResult}
				<ConnectionEvidence result={testResult} />
			{/if}
			{#if error}
				<div class="form-error" role="alert">{error}</div>
			{/if}

			<div class="form-actions">
				<Button variant="secondary" size="sm" loading={isTesting} onclick={handleTest}>
					Test connection
				</Button>
				<Button variant="primary" size="sm" disabled={isSaving} onclick={handleContinue}
					>Continue</Button
				>
			</div>
		</div>
	{/if}

	{#if !selectedProvider && !savedProvider}
		<div class="step-action">
			<Button variant="secondary" size="sm" onclick={handleSkip}>Skip for now</Button>
		</div>
	{/if}
</div>

<style>
	.provider-step {
		display: flex;
		flex-direction: column;
		gap: var(--space-4);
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

	.provider-grid {
		display: grid;
		grid-template-columns: repeat(2, 1fr);
		gap: var(--space-2);
	}

	@media (max-width: 480px) {
		.provider-grid {
			grid-template-columns: 1fr;
		}
	}

	.provider-card {
		display: flex;
		flex-direction: column;
		gap: var(--space-1);
		padding: var(--space-3) var(--space-4);
		border: 1px solid var(--color-border-subtle);
		border-radius: var(--radius-lg);
		background: var(--color-surface);
		cursor: pointer;
		text-align: left;
		font-family: var(--font-sans);
		transition:
			border-color var(--duration-fast) var(--ease-out),
			background-color var(--duration-fast) var(--ease-out);
	}

	.provider-card:hover {
		border-color: var(--color-border-default);
		background: var(--color-state-hover-bg);
	}

	.provider-card.selected {
		border-color: var(--color-accent);
		background: var(--color-accent-subtle-bg);
	}

	.provider-card:focus-visible {
		outline: 2px solid var(--color-border-focus);
		outline-offset: -2px;
	}

	.provider-label {
		font-size: var(--font-size-sm);
		font-weight: var(--font-weight-medium);
		color: var(--color-text-primary);
	}

	.provider-desc {
		font-size: var(--font-size-xs);
		color: var(--color-text-tertiary);
	}

	.provider-form {
		display: flex;
		flex-direction: column;
		gap: var(--space-3);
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

	.field-input {
		height: var(--space-10);
		padding: 0 var(--space-3);
		border: 1px solid var(--color-border-default);
		border-radius: var(--radius-md);
		background: var(--color-surface);
		font-size: var(--font-size-sm);
		color: var(--color-text-primary);
		font-family: var(--font-mono, var(--font-sans));
	}

	.field-input:focus {
		outline: none;
		border-color: var(--color-border-focus);
		box-shadow: 0 0 0 1px var(--color-border-focus);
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
		margin-top: var(--space-1);
	}

	.test-section {
		display: flex;
		flex-direction: column;
		gap: var(--space-3);
		align-items: center;
	}

	.saved-badge {
		display: inline-flex;
		align-items: center;
		gap: var(--space-2);
		padding: var(--space-2) var(--space-4);
		border-radius: var(--radius-full);
		background: transparent;
		border: 1px solid var(--color-border-default);
		color: var(--color-text-secondary);
		font-size: var(--font-size-sm);
		font-weight: var(--font-weight-medium);
	}

	.step-action {
		display: flex;
		justify-content: center;
		margin-top: auto;
	}

	@media (prefers-reduced-motion: reduce) {
		.provider-card {
			transition: none;
		}
	}
</style>
