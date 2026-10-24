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
	import type { BackgroundTasksConfig } from '#lib/admin/types.ts';
	import Spinner from '../Spinner.svelte';
	import Button from '../Button.svelte';

	const CONFIG_KEY = 'background-tasks';

	const DEFAULTS: BackgroundTasksConfig = {
		autoTitlingEnabled: true,
		localTaskModel: undefined,
		externalTaskModel: undefined,
		titleGenerationPrompt: undefined,
		syncTimeoutSeconds: 5,
		titleMaxOutputTokens: 100
	};

	let loading = $state(true);
	let saving = $state(false);
	let loadError = $state('');

	let autoTitlingEnabled = $state(DEFAULTS.autoTitlingEnabled!);
	let localTaskModel = $state('');
	let externalTaskModel = $state('');
	let titleGenerationPrompt = $state('');
	let syncTimeoutSeconds = $state(String(DEFAULTS.syncTimeoutSeconds));
	let titleMaxOutputTokens = $state(String(DEFAULTS.titleMaxOutputTokens));

	let serverSnapshot = $state('');

	const currentSnapshot = $derived(
		JSON.stringify({
			autoTitlingEnabled,
			localTaskModel,
			externalTaskModel,
			titleGenerationPrompt,
			syncTimeoutSeconds,
			titleMaxOutputTokens
		})
	);

	const isDirty = $derived(currentSnapshot !== serverSnapshot);

	onMount(() => {
		loadConfig();
	});

	async function loadConfig() {
		loading = true;
		loadError = '';
		try {
			const entry = await adminApi.getConfig<BackgroundTasksConfig>(CONFIG_KEY);
			applyValues(entry.value);
		} catch (err: unknown) {
			if (err instanceof Error && err.message.includes('404')) {
				applyValues(DEFAULTS);
			} else {
				loadError = err instanceof Error ? err.message : 'Failed to load configuration';
			}
		} finally {
			loading = false;
		}
	}

	function applyValues(cfg: BackgroundTasksConfig) {
		autoTitlingEnabled = cfg.autoTitlingEnabled ?? DEFAULTS.autoTitlingEnabled!;
		localTaskModel = cfg.localTaskModel ?? '';
		externalTaskModel = cfg.externalTaskModel ?? '';
		titleGenerationPrompt = cfg.titleGenerationPrompt ?? '';
		syncTimeoutSeconds = String(cfg.syncTimeoutSeconds ?? DEFAULTS.syncTimeoutSeconds);
		titleMaxOutputTokens = String(cfg.titleMaxOutputTokens ?? DEFAULTS.titleMaxOutputTokens);
		serverSnapshot = JSON.stringify({
			autoTitlingEnabled,
			localTaskModel,
			externalTaskModel,
			titleGenerationPrompt,
			syncTimeoutSeconds,
			titleMaxOutputTokens
		});
	}

	function resetToDefaults() {
		applyValues(DEFAULTS);
	}

	async function handleSave() {
		if (!isDirty || saving) return;
		saving = true;
		try {
			const value: BackgroundTasksConfig = {
				autoTitlingEnabled,
				syncTimeoutSeconds: parsePositiveInt(syncTimeoutSeconds, DEFAULTS.syncTimeoutSeconds!),
				titleMaxOutputTokens: parsePositiveInt(titleMaxOutputTokens, DEFAULTS.titleMaxOutputTokens!)
			};
			if (localTaskModel.trim()) value.localTaskModel = localTaskModel.trim();
			if (externalTaskModel.trim()) value.externalTaskModel = externalTaskModel.trim();
			if (titleGenerationPrompt.trim()) value.titleGenerationPrompt = titleGenerationPrompt.trim();

			const entry = await adminApi.writeConfig<BackgroundTasksConfig>(CONFIG_KEY, { value });
			applyValues(entry.value);
			toast.success('Background tasks configuration saved');
		} catch (err) {
			toast.error(err instanceof Error ? err.message : 'Failed to save configuration');
		} finally {
			saving = false;
		}
	}

	function parsePositiveInt(raw: string, fallback: number): number {
		const n = parseInt(raw, 10);
		return Number.isFinite(n) && n > 0 ? n : fallback;
	}
</script>

<div class="config-panel">
	{#if loading}
		<div class="loading-state"><Spinner size="md" /></div>
	{:else if loadError}
		<div class="error-state">
			<p class="error-text">{loadError}</p>
			<Button variant="secondary" size="sm" onclick={loadConfig}>Retry</Button>
		</div>
	{:else}
		<div class="config-form">
			<div class="form-section">
				<h4 class="form-section-title">Title generation</h4>

				<div class="form-row form-row-toggle">
					<label class="toggle-label">
						<input type="checkbox" bind:checked={autoTitlingEnabled} />
						<span class="toggle-text">Auto-titling enabled</span>
					</label>
					<p class="form-hint">
						Automatically generate conversation titles using AI when a conversation starts.
					</p>
				</div>

				<div class="form-row">
					<label class="form-label" for="bt-local-model">Local task model</label>
					<input
						id="bt-local-model"
						class="form-input"
						type="text"
						placeholder="e.g. llama3.2:3b"
						bind:value={localTaskModel}
					/>
					<p class="form-hint">
						Model used for local background tasks. Leave empty to use the system default.
					</p>
				</div>

				<div class="form-row">
					<label class="form-label" for="bt-external-model">External task model</label>
					<input
						id="bt-external-model"
						class="form-input"
						type="text"
						placeholder="e.g. gpt-4o-mini"
						bind:value={externalTaskModel}
					/>
					<p class="form-hint">
						Model used for external API background tasks. Leave empty to use the system default.
					</p>
				</div>
			</div>

			<div class="form-section">
				<h4 class="form-section-title">Generation parameters</h4>

				<div class="form-row-pair">
					<div class="form-row">
						<label class="form-label" for="bt-timeout">Sync timeout (seconds)</label>
						<input
							id="bt-timeout"
							class="form-input form-input-narrow"
							type="number"
							min="1"
							max="120"
							bind:value={syncTimeoutSeconds}
						/>
					</div>

					<div class="form-row">
						<label class="form-label" for="bt-max-tokens">Max output tokens</label>
						<input
							id="bt-max-tokens"
							class="form-input form-input-narrow"
							type="number"
							min="1"
							max="4096"
							bind:value={titleMaxOutputTokens}
						/>
					</div>
				</div>

				<div class="form-row">
					<label class="form-label" for="bt-prompt">Title generation prompt</label>
					<textarea
						id="bt-prompt"
						class="form-textarea"
						rows="5"
						placeholder="Custom prompt for generating conversation titles..."
						bind:value={titleGenerationPrompt}></textarea>
					<p class="form-hint">
						Override the default system prompt used for title generation. Leave empty to use the
						built-in prompt.
					</p>
				</div>
			</div>

			<div class="form-actions">
				<Button variant="ghost" size="sm" onclick={resetToDefaults} disabled={saving}>
					Reset to defaults
				</Button>
				<Button
					variant="primary"
					size="sm"
					onclick={handleSave}
					disabled={!isDirty}
					loading={saving}
				>
					Save changes
				</Button>
			</div>
		</div>
	{/if}
</div>

<style>
	.config-panel {
		display: flex;
		flex-direction: column;
	}

	.loading-state {
		display: flex;
		justify-content: center;
		padding: var(--space-6);
	}

	.error-state {
		display: flex;
		flex-direction: column;
		align-items: center;
		gap: var(--space-2);
		padding: var(--space-4);
	}

	.error-text {
		font-size: var(--font-size-sm);
		color: var(--color-feedback-error-fg);
	}

	.config-form {
		display: flex;
		flex-direction: column;
		gap: var(--space-5);
	}

	.form-section {
		display: flex;
		flex-direction: column;
		gap: var(--space-3);
	}

	.form-section-title {
		font-size: var(--font-size-xs);
		font-weight: var(--font-weight-semibold);
		color: var(--color-text-secondary);
		text-transform: uppercase;
		letter-spacing: 0.04em;
		margin: 0;
	}

	.form-row {
		display: flex;
		flex-direction: column;
		gap: var(--space-1);
	}

	.form-row-toggle {
		gap: var(--space-0_5);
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

	.form-hint {
		font-size: var(--font-size-xs);
		color: var(--color-text-tertiary);
		margin: 0;
		line-height: 1.4;
	}

	.toggle-label {
		display: flex;
		align-items: center;
		gap: var(--space-2);
		font-size: var(--font-size-sm);
		color: var(--color-text-primary);
		cursor: pointer;
	}

	.toggle-text {
		font-weight: var(--font-weight-medium);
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

	.form-input-narrow {
		max-width: 160px;
	}

	.form-textarea {
		resize: vertical;
		min-height: 5rem;
		font-family: var(--font-mono);
		font-size: var(--font-size-xs);
	}

	.form-actions {
		display: flex;
		justify-content: flex-end;
		gap: var(--space-2);
		padding-top: var(--space-2);
		border-top: 1px solid var(--color-border-subtle);
	}

	@media (max-width: 480px) {
		.form-row-pair {
			grid-template-columns: 1fr;
		}
	}
</style>
