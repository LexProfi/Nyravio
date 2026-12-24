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
	import { HttpError } from '#lib/api/types.ts';
	import type { PersonalMemoryConfig } from '#lib/admin/types.ts';
	import Spinner from '../Spinner.svelte';
	import Button from '../Button.svelte';

	const CONFIG_KEY = 'personal-memory';

	const DEFAULTS: PersonalMemoryConfig = {
		memoryModuleEnabled: true,
		autoInjectionEnabled: true,
		toolExposureEnabled: true,
		maxFactsPerUser: 500,
		topKRetrieval: 10,
		minRelevanceScore: 0.0,
		perConversationMemoryExtractionDefault: true
	};

	let loading = $state(true);
	let saving = $state(false);
	let loadError = $state('');

	let memoryModuleEnabled = $state(DEFAULTS.memoryModuleEnabled!);
	let autoInjectionEnabled = $state(DEFAULTS.autoInjectionEnabled!);
	let toolExposureEnabled = $state(DEFAULTS.toolExposureEnabled!);
	let maxFactsPerUser = $state(String(DEFAULTS.maxFactsPerUser));
	let topKRetrieval = $state(String(DEFAULTS.topKRetrieval));
	let minRelevanceScore = $state(String(DEFAULTS.minRelevanceScore));
	let perConversationMemoryExtractionDefault = $state(
		DEFAULTS.perConversationMemoryExtractionDefault!
	);

	let serverSnapshot = $state('');

	const currentSnapshot = $derived(
		JSON.stringify({
			memoryModuleEnabled,
			autoInjectionEnabled,
			toolExposureEnabled,
			maxFactsPerUser,
			topKRetrieval,
			minRelevanceScore,
			perConversationMemoryExtractionDefault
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
			const entry = await adminApi.getConfig<PersonalMemoryConfig>(CONFIG_KEY);
			applyValues(entry.value);
		} catch (err: unknown) {
			if (err instanceof HttpError && err.status === 404) {
				applyValues(DEFAULTS);
			} else {
				loadError = err instanceof Error ? err.message : 'Failed to load configuration';
			}
		} finally {
			loading = false;
		}
	}

	function applyValues(cfg: PersonalMemoryConfig, updateSnapshot = true) {
		memoryModuleEnabled = cfg.memoryModuleEnabled ?? DEFAULTS.memoryModuleEnabled!;
		autoInjectionEnabled = cfg.autoInjectionEnabled ?? DEFAULTS.autoInjectionEnabled!;
		toolExposureEnabled = cfg.toolExposureEnabled ?? DEFAULTS.toolExposureEnabled!;
		maxFactsPerUser = String(cfg.maxFactsPerUser ?? DEFAULTS.maxFactsPerUser);
		topKRetrieval = String(cfg.topKRetrieval ?? DEFAULTS.topKRetrieval);
		minRelevanceScore = String(cfg.minRelevanceScore ?? DEFAULTS.minRelevanceScore);
		perConversationMemoryExtractionDefault =
			cfg.perConversationMemoryExtractionDefault ??
			DEFAULTS.perConversationMemoryExtractionDefault!;
		if (updateSnapshot) {
			serverSnapshot = JSON.stringify({
				memoryModuleEnabled,
				autoInjectionEnabled,
				toolExposureEnabled,
				maxFactsPerUser,
				topKRetrieval,
				minRelevanceScore,
				perConversationMemoryExtractionDefault
			});
		}
	}

	function resetToDefaults() {
		applyValues(DEFAULTS, false);
	}

	async function handleSave() {
		if (!isDirty || saving) return;
		saving = true;
		try {
			const value: PersonalMemoryConfig = {
				memoryModuleEnabled,
				autoInjectionEnabled,
				toolExposureEnabled,
				maxFactsPerUser: parsePositiveInt(maxFactsPerUser, DEFAULTS.maxFactsPerUser!),
				topKRetrieval: parsePositiveInt(topKRetrieval, DEFAULTS.topKRetrieval!),
				minRelevanceScore: parseFloat(minRelevanceScore) || DEFAULTS.minRelevanceScore!,
				perConversationMemoryExtractionDefault
			};

			const entry = await adminApi.writeConfig<PersonalMemoryConfig>(CONFIG_KEY, { value });
			applyValues(entry.value);
			toast.success('Personal memory configuration saved');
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
				<h4 class="form-section-title">Module</h4>

				<div class="form-row form-row-toggle">
					<label class="toggle-label">
						<input type="checkbox" bind:checked={memoryModuleEnabled} />
						<span class="toggle-text">Memory module enabled</span>
					</label>
					<p class="form-hint">
						Enable the personal memory system that learns and retains user-specific facts across
						conversations.
					</p>
				</div>

				<div class="form-row form-row-toggle">
					<label class="toggle-label">
						<input type="checkbox" bind:checked={perConversationMemoryExtractionDefault} />
						<span class="toggle-text">Auto-extraction per conversation</span>
					</label>
					<p class="form-hint">
						Allow models to save and forget facts in new conversations. This setting leaves existing
						conversations and automatic recall unchanged.
					</p>
				</div>
			</div>

			<div class="form-section">
				<h4 class="form-section-title">Injection & tools</h4>

				<div class="form-row form-row-toggle">
					<label class="toggle-label">
						<input type="checkbox" bind:checked={autoInjectionEnabled} />
						<span class="toggle-text">Auto-injection into context</span>
					</label>
					<p class="form-hint">
						Include persistent preferences and relevant facts automatically. Tool access is
						independent.
					</p>
				</div>

				<div class="form-row form-row-toggle">
					<label class="toggle-label">
						<input type="checkbox" bind:checked={toolExposureEnabled} />
						<span class="toggle-text">Expose memory tools to AI</span>
					</label>
					<p class="form-hint">
						Allow compatible models to search memory and request changes. Automatic recall is
						separate.
					</p>
				</div>
			</div>

			<div class="form-section">
				<h4 class="form-section-title">Limits & retrieval</h4>

				<div class="form-row-pair">
					<div class="form-row">
						<label class="form-label" for="pm-max-facts">Max facts per user</label>
						<input
							id="pm-max-facts"
							class="form-input form-input-narrow"
							type="number"
							min="1"
							max="10000"
							bind:value={maxFactsPerUser}
						/>
						<p class="form-hint">Upper limit on stored personal facts.</p>
					</div>

					<div class="form-row">
						<label class="form-label" for="pm-top-k">Top-K retrieval</label>
						<input
							id="pm-top-k"
							class="form-input form-input-narrow"
							type="number"
							min="1"
							max="100"
							bind:value={topKRetrieval}
						/>
						<p class="form-hint">
							Maximum automatic matches. Always-applied preferences and tool searches have separate
							limits.
						</p>
					</div>
				</div>

				<div class="form-row">
					<label class="form-label" for="pm-min-score">Minimum relevance score</label>
					<input
						id="pm-min-score"
						class="form-input form-input-narrow"
						type="number"
						min="0"
						max="1"
						step="0.05"
						bind:value={minRelevanceScore}
					/>
					<p class="form-hint">
						At zero, automatic recall needs matching terms. Search tools can return semantic leads.
						A positive score sets the minimum semantic similarity for both. Preferences bypass
						scoring.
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
					disabled={!isDirty || saving}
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

	.form-input {
		padding: var(--space-2) var(--space-3);
		border: 1px solid var(--color-border-default);
		border-radius: var(--radius-md);
		background: var(--color-surface-elevated);
		color: var(--color-text-primary);
		font-family: var(--font-sans);
		font-size: var(--font-size-sm);
	}

	.form-input:focus {
		outline: none;
		border-color: var(--color-border-focus);
		box-shadow: 0 0 0 1px var(--color-border-focus);
	}

	.form-input::placeholder {
		color: var(--color-text-disabled);
	}

	.form-input-narrow {
		max-width: 160px;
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
