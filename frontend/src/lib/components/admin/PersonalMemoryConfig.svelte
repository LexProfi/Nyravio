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
	import ConfigHistory from './ConfigHistory.svelte';
	import { registerDraft } from '#lib/admin/drafts.ts';
	let version = $state('absent');
	registerDraft(
		() => !loading && !loadError && isDirty,
		handleSave,
		() => saving
	);

	import { integer } from '#lib/admin/numbers.ts';
	import { onMount } from 'svelte';
	import { toast } from 'svelte-sonner';
	import { adminApi } from '#lib/admin/api.ts';
	import { HttpError } from '#lib/api/types.ts';
	import type { PersonalMemoryConfig } from '#lib/admin/types.ts';
	import PromptField from './PromptField.svelte';
	import Spinner from '../Spinner.svelte';
	import Button from '../Button.svelte';

	const CONFIG_KEY = 'personal-memory';

	let DEFAULTS = $state<PersonalMemoryConfig>({});
	let form = $state<HTMLDivElement>();

	let suspended = $state(false);
	let memoryToolInstruction = $state('');
	let userProfileOpeningLine = $state('');
	let userProfileTrailingLine = $state('');
	let loading = $state(true);
	let saving = $state(false);
	let loadError = $state('');

	let memoryModuleEnabled = $state(false);
	let autoInjectionEnabled = $state(false);
	let toolExposureEnabled = $state(false);
	let maxFactsPerUser = $state('');
	let topKRetrieval = $state('');
	let minRelevanceScore = $state('');
	let perConversationMemoryExtractionDefault = $state(false);

	let serverSnapshot = $state('');

	const currentSnapshot = $derived(
		JSON.stringify({
			memoryModuleEnabled,
			autoInjectionEnabled,
			toolExposureEnabled,
			maxFactsPerUser,
			topKRetrieval,
			minRelevanceScore,
			perConversationMemoryExtractionDefault,
			memoryToolInstruction,
			userProfileOpeningLine,
			userProfileTrailingLine
		})
	);

	const isDirty = $derived(currentSnapshot !== serverSnapshot);

	onMount(() => {
		loadConfig();
	});

	async function loadConfig() {
		version = 'absent';
		loading = true;
		loadError = '';
		try {
			DEFAULTS = (await adminApi.promptDefaults()).memory;
			if (!DEFAULTS || typeof DEFAULTS.memoryModuleEnabled !== 'boolean')
				throw new Error('Configuration defaults unavailable');
		} catch {
			loading = false;
			loadError = 'Unable to load the server defaults.';
			return;
		}
		try {
			const entry = await adminApi.getConfig<PersonalMemoryConfig>(CONFIG_KEY);
			version = entry.version ?? 'absent';
			suspended = entry.moduleState === 'SUSPENDED';
			applyValues(entry.value ?? {});
		} catch (err: unknown) {
			if (err instanceof HttpError && err.status === 404) {
				applyValues({});
			} else {
				loadError = err instanceof Error ? err.message : 'Failed to load configuration';
			}
		} finally {
			loading = false;
		}
	}

	function applyValues(cfg: PersonalMemoryConfig, updateSnapshot = true) {
		memoryToolInstruction = cfg.memoryToolInstruction ?? '';
		userProfileOpeningLine = cfg.userProfileOpeningLine ?? '';
		userProfileTrailingLine = cfg.userProfileTrailingLine ?? '';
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
				perConversationMemoryExtractionDefault,
				memoryToolInstruction,
				userProfileOpeningLine,
				userProfileTrailingLine
			});
		}
	}

	function resetToDefaults() {
		applyValues({}, false);
	}

	async function handleSave(expectedVersion = version) {
		if (!isDirty || saving) return;
		if (form?.querySelector(':invalid')) {
			toast.error('Check the numeric limits.');
			return;
		}
		saving = true;
		try {
			const value: PersonalMemoryConfig = {
				memoryModuleEnabled,
				autoInjectionEnabled,
				toolExposureEnabled,
				maxFactsPerUser: integer(maxFactsPerUser, 1, 10000),
				topKRetrieval: integer(topKRetrieval, 1, 100),
				minRelevanceScore: Number(minRelevanceScore),
				perConversationMemoryExtractionDefault,
				memoryToolInstruction,
				userProfileOpeningLine,
				userProfileTrailingLine
			};

			const baseline = JSON.parse(serverSnapshot);
			const changes = Object.fromEntries(
				Object.entries(value).filter(([key, item]) => String(item) !== String(baseline[key]))
			);
			const entry = await adminApi.writeConfig<PersonalMemoryConfig>(CONFIG_KEY, {
				expectedVersion,
				value: changes
			});
			version = entry.version ?? 'absent';
			suspended = entry.moduleState === 'SUSPENDED';
			applyValues(entry.value ?? {});
			toast.success('Personal memory configuration saved');
		} catch (err) {
			toast.error(err instanceof Error ? err.message : 'Failed to save configuration');
		} finally {
			saving = false;
		}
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
	{:else if suspended}
		<div role="alert">
			Personal memory is suspended. Automatic operations are blocked. Review and confirm the
			configuration before reactivating it.
		</div>
		<Button
			variant="secondary"
			size="sm"
			onclick={() => {
				const instructions = {
					memoryToolInstruction,
					userProfileOpeningLine,
					userProfileTrailingLine
				};
				applyValues(instructions, false);
				suspended = false;
				serverSnapshot = '{}';
			}}>Review recovery defaults</Button
		>
	{:else}
		<ConfigHistory
			section={CONFIG_KEY}
			dirty={isDirty || saving}
			reload={loadConfig}
			saveReviewed={handleSave}
			{version}
		/>
		<div inert={saving} class="config-form" bind:this={form}>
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
							required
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
							required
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
						required
						min="0"
						max="1"
						step="0.05"
						bind:value={minRelevanceScore}
					/>
					<p class="form-hint">
						At zero, search can flag uncertain leads but only term matches disclose facts. A
						positive score sets the minimum semantic similarity for both. Preferences bypass
						scoring.
					</p>
				</div>
			</div>

			<details class="form-section">
				<summary>Advanced instructions</summary>
				<PromptField
					id="memory-tool"
					label="Memory tool guidance"
					builtin={DEFAULTS.memoryToolInstruction}
					bind:value={memoryToolInstruction}
				/>
				<PromptField
					id="memory-opening"
					label="Profile introduction"
					builtin={DEFAULTS.userProfileOpeningLine}
					bind:value={userProfileOpeningLine}
				/>
				<PromptField
					id="memory-closing"
					label="Profile closing line"
					builtin={DEFAULTS.userProfileTrailingLine}
					bind:value={userProfileTrailingLine}
				/>
			</details>
			<div class="form-actions">
				<Button variant="ghost" size="sm" onclick={resetToDefaults} disabled={saving}>
					Reset to defaults
				</Button>
				<Button
					variant="primary"
					size="sm"
					onclick={() => handleSave()}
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
