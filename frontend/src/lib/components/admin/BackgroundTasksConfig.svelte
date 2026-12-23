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
	import type { BackgroundTasksConfig } from '#lib/admin/types.ts';
	import { modelStore } from '#lib/model/store.svelte.ts';
	import Spinner from '../Spinner.svelte';
	import Button from '../Button.svelte';

	const CONFIG_KEY = 'background-tasks';

	const DEFAULTS: BackgroundTasksConfig = {
		autoTitlingEnabled: true,
		localTaskModel: undefined,
		externalTaskModel: undefined,
		titleGenerationPrompt: undefined,
		syncTimeoutSeconds: 5,
		titleMaxOutputTokens: 100,
		followUpSuggestionsEnabled: true,
		followUpGenerationPrompt: undefined,
		followUpSuggestionMaxOutputTokens: 200,
		autocompleteEnabled: false,
		autocompleteMaxInputLength: -1,
		emojiGenerationPrompt: undefined,
		autocompleteGenerationPrompt: undefined,
		imagePromptGenerationPrompt: undefined,
		voiceModePromptOverride: undefined,
		autocompleteMaxOutputTokens: 500,
		defaultMaxOutputTokens: 200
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
	let followUpSuggestionsEnabled = $state(DEFAULTS.followUpSuggestionsEnabled!);
	let followUpGenerationPrompt = $state('');
	let followUpSuggestionMaxOutputTokens = $state(
		String(DEFAULTS.followUpSuggestionMaxOutputTokens)
	);
	let autocompleteEnabled = $state(DEFAULTS.autocompleteEnabled!);
	let autocompleteMaxInputLength = $state(String(DEFAULTS.autocompleteMaxInputLength));
	let emojiGenerationPrompt = $state('');
	let autocompleteGenerationPrompt = $state('');
	let imagePromptGenerationPrompt = $state('');
	let voiceModePromptOverride = $state('');
	let autocompleteMaxOutputTokens = $state(String(DEFAULTS.autocompleteMaxOutputTokens));
	let defaultMaxOutputTokens = $state(String(DEFAULTS.defaultMaxOutputTokens));

	let serverSnapshot = $state('');

	const currentSnapshot = $derived(
		JSON.stringify({
			autoTitlingEnabled,
			localTaskModel,
			externalTaskModel,
			titleGenerationPrompt,
			syncTimeoutSeconds,
			titleMaxOutputTokens,
			followUpSuggestionsEnabled,
			followUpGenerationPrompt,
			followUpSuggestionMaxOutputTokens,
			autocompleteEnabled,
			autocompleteMaxInputLength,
			emojiGenerationPrompt,
			autocompleteGenerationPrompt,
			imagePromptGenerationPrompt,
			voiceModePromptOverride,
			autocompleteMaxOutputTokens,
			defaultMaxOutputTokens
		})
	);

	function unavailable(value: string) {
		return !!value && !modelStore.models.some((m) => m.id === value || m.baseModelId === value);
	}
	const invalidSelection = $derived(unavailable(localTaskModel) || unavailable(externalTaskModel));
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
			if (err instanceof HttpError && err.status === 404) {
				applyValues(DEFAULTS);
			} else {
				loadError = err instanceof Error ? err.message : 'Failed to load configuration';
			}
		} finally {
			loading = false;
		}
	}

	function applyValues(cfg: BackgroundTasksConfig, updateSnapshot = true) {
		autoTitlingEnabled = cfg.autoTitlingEnabled ?? DEFAULTS.autoTitlingEnabled!;
		localTaskModel = cfg.localTaskModel ?? '';
		externalTaskModel = cfg.externalTaskModel ?? '';
		titleGenerationPrompt = cfg.titleGenerationPrompt ?? '';
		syncTimeoutSeconds = String(cfg.syncTimeoutSeconds ?? DEFAULTS.syncTimeoutSeconds);
		titleMaxOutputTokens = String(cfg.titleMaxOutputTokens ?? DEFAULTS.titleMaxOutputTokens);
		followUpSuggestionsEnabled =
			cfg.followUpSuggestionsEnabled ?? DEFAULTS.followUpSuggestionsEnabled!;
		followUpGenerationPrompt = cfg.followUpGenerationPrompt ?? '';
		followUpSuggestionMaxOutputTokens = String(
			cfg.followUpSuggestionMaxOutputTokens ?? DEFAULTS.followUpSuggestionMaxOutputTokens
		);
		autocompleteEnabled = cfg.autocompleteEnabled ?? DEFAULTS.autocompleteEnabled!;
		autocompleteMaxInputLength = String(
			cfg.autocompleteMaxInputLength ?? DEFAULTS.autocompleteMaxInputLength
		);
		emojiGenerationPrompt = cfg.emojiGenerationPrompt ?? '';
		autocompleteGenerationPrompt = cfg.autocompleteGenerationPrompt ?? '';
		imagePromptGenerationPrompt = cfg.imagePromptGenerationPrompt ?? '';
		voiceModePromptOverride = cfg.voiceModePromptOverride ?? '';
		autocompleteMaxOutputTokens = String(
			cfg.autocompleteMaxOutputTokens ?? DEFAULTS.autocompleteMaxOutputTokens
		);
		defaultMaxOutputTokens = String(cfg.defaultMaxOutputTokens ?? DEFAULTS.defaultMaxOutputTokens);
		if (updateSnapshot) {
			serverSnapshot = JSON.stringify({
				autoTitlingEnabled,
				localTaskModel,
				externalTaskModel,
				titleGenerationPrompt,
				syncTimeoutSeconds,
				titleMaxOutputTokens,
				followUpSuggestionsEnabled,
				followUpGenerationPrompt,
				followUpSuggestionMaxOutputTokens,
				autocompleteEnabled,
				autocompleteMaxInputLength,
				emojiGenerationPrompt,
				autocompleteGenerationPrompt,
				imagePromptGenerationPrompt,
				voiceModePromptOverride,
				autocompleteMaxOutputTokens,
				defaultMaxOutputTokens
			});
		}
	}

	function resetToDefaults() {
		applyValues(DEFAULTS, false);
	}

	async function handleSave() {
		if (!isDirty || saving || invalidSelection) return;
		saving = true;
		try {
			const value: BackgroundTasksConfig = {
				autoTitlingEnabled,
				followUpSuggestionsEnabled,
				autocompleteEnabled,
				syncTimeoutSeconds: parsePositiveInt(syncTimeoutSeconds, DEFAULTS.syncTimeoutSeconds!),
				titleMaxOutputTokens: parsePositiveInt(
					titleMaxOutputTokens,
					DEFAULTS.titleMaxOutputTokens!
				),
				followUpSuggestionMaxOutputTokens: parsePositiveInt(
					followUpSuggestionMaxOutputTokens,
					DEFAULTS.followUpSuggestionMaxOutputTokens!
				),
				autocompleteMaxInputLength: parseInt(autocompleteMaxInputLength, 10) || -1,
				autocompleteMaxOutputTokens: parsePositiveInt(
					autocompleteMaxOutputTokens,
					DEFAULTS.autocompleteMaxOutputTokens!
				),
				defaultMaxOutputTokens: parsePositiveInt(
					defaultMaxOutputTokens,
					DEFAULTS.defaultMaxOutputTokens!
				)
			};
			value.localTaskModel = localTaskModel.trim();
			value.externalTaskModel = externalTaskModel.trim();
			if (titleGenerationPrompt.trim()) value.titleGenerationPrompt = titleGenerationPrompt.trim();
			if (followUpGenerationPrompt.trim())
				value.followUpGenerationPrompt = followUpGenerationPrompt.trim();
			if (emojiGenerationPrompt.trim()) value.emojiGenerationPrompt = emojiGenerationPrompt.trim();
			if (autocompleteGenerationPrompt.trim())
				value.autocompleteGenerationPrompt = autocompleteGenerationPrompt.trim();
			if (imagePromptGenerationPrompt.trim())
				value.imagePromptGenerationPrompt = imagePromptGenerationPrompt.trim();
			if (voiceModePromptOverride.trim())
				value.voiceModePromptOverride = voiceModePromptOverride.trim();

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
				<h4 class="form-section-title">Model selection</h4>

				{#if modelStore.loadError}
					<Button variant="secondary" size="sm" onclick={() => modelStore.loadModels()}
						>Retry loading models</Button
					>
				{:else if modelStore.isLoading && !modelStore.models.length}
					<p class="form-hint">Loading models…</p>
				{:else if invalidSelection}
					<p class="error-text">
						Select an available model or use the system default before saving.
					</p>
				{:else if modelStore.models.length === 0}
					<p class="form-hint form-hint-info">
						No models configured yet. Add models in the Models tab to select task-specific models
						here.
					</p>
				{/if}

				<div class="form-row">
					<label class="form-label" for="bt-local-model">Local task model</label>
					<select id="bt-local-model" class="form-input" bind:value={localTaskModel}>
						{#if localTaskModel && !modelStore.models.some((m) => m.id === localTaskModel) && !unavailable(localTaskModel)}
							<option value={localTaskModel}>{localTaskModel}</option>
						{/if}
						{#if unavailable(localTaskModel)}<option disabled value={localTaskModel}
								>Unavailable model</option
							>{/if}
						<option value="">System default</option>
						{#each modelStore.models as m (m.id)}
							<option value={m.id}>
								{m.displayName}{m.baseModelId ? ` (${m.baseModelId})` : ''}
							</option>
						{/each}
					</select>
					<p class="form-hint">
						Model used for local background tasks. Leave empty to use the system default.
					</p>
				</div>

				<div class="form-row">
					<label class="form-label" for="bt-external-model">External task model</label>
					<select id="bt-external-model" class="form-input" bind:value={externalTaskModel}>
						{#if externalTaskModel && !modelStore.models.some((m) => m.id === externalTaskModel) && !unavailable(externalTaskModel)}
							<option value={externalTaskModel}>{externalTaskModel}</option>
						{/if}
						{#if unavailable(externalTaskModel)}<option disabled value={externalTaskModel}
								>Unavailable model</option
							>{/if}
						<option value="">System default</option>
						{#each modelStore.models as m (m.id)}
							<option value={m.id}>
								{m.displayName}{m.baseModelId ? ` (${m.baseModelId})` : ''}
							</option>
						{/each}
					</select>
					<p class="form-hint">
						Model used for external API background tasks. Leave empty to use the system default.
					</p>
				</div>
			</div>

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
					<label class="form-label" for="bt-title-max-tokens">Title max output tokens</label>
					<input
						id="bt-title-max-tokens"
						class="form-input form-input-narrow"
						type="number"
						min="1"
						max="4096"
						bind:value={titleMaxOutputTokens}
					/>
				</div>

				<div class="form-row">
					<label class="form-label" for="bt-title-prompt">Title generation prompt</label>
					<textarea
						id="bt-title-prompt"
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

			<div class="form-section">
				<h4 class="form-section-title">Follow-up suggestions</h4>

				<div class="form-row form-row-toggle">
					<label class="toggle-label">
						<input type="checkbox" bind:checked={followUpSuggestionsEnabled} />
						<span class="toggle-text">Follow-up suggestions enabled</span>
					</label>
					<p class="form-hint">
						Generate follow-up question suggestions after each assistant reply.
					</p>
				</div>

				<div class="form-row">
					<label class="form-label" for="bt-followup-max-tokens">Follow-up max output tokens</label>
					<input
						id="bt-followup-max-tokens"
						class="form-input form-input-narrow"
						type="number"
						min="1"
						max="4096"
						bind:value={followUpSuggestionMaxOutputTokens}
					/>
				</div>

				<div class="form-row">
					<label class="form-label" for="bt-followup-prompt">Follow-up generation prompt</label>
					<textarea
						id="bt-followup-prompt"
						class="form-textarea"
						rows="5"
						placeholder="Custom prompt for generating follow-up suggestions..."
						bind:value={followUpGenerationPrompt}></textarea>
					<p class="form-hint">
						Override the default system prompt used for follow-up suggestion generation. Leave empty
						to use the built-in prompt.
					</p>
				</div>
			</div>

			<div class="form-section">
				<h4 class="form-section-title">Emoji reaction</h4>

				<div class="form-row">
					<label class="form-label" for="bt-emoji-prompt">Emoji generation prompt</label>
					<textarea
						id="bt-emoji-prompt"
						class="form-textarea"
						rows="4"
						placeholder="Custom prompt for selecting emoji reactions..."
						bind:value={emojiGenerationPrompt}></textarea>
					<p class="form-hint">
						Override the default system prompt used for emoji reaction selection. Leave empty to use
						the built-in prompt.
					</p>
				</div>
			</div>

			<div class="form-section">
				<h4 class="form-section-title">Autocomplete</h4>

				<div class="form-row form-row-toggle">
					<label class="toggle-label">
						<input type="checkbox" bind:checked={autocompleteEnabled} />
						<span class="toggle-text">Autocomplete enabled</span>
					</label>
					<p class="form-hint">
						Enable AI-powered autocomplete in the message composer. Off by default due to higher
						call rate and cost impact.
					</p>
				</div>

				<div class="form-row-pair">
					<div class="form-row">
						<label class="form-label" for="bt-autocomplete-max-input">Max input length</label>
						<input
							id="bt-autocomplete-max-input"
							class="form-input form-input-narrow"
							type="number"
							min="-1"
							bind:value={autocompleteMaxInputLength}
						/>
						<p class="form-hint">Max characters sent to the model. -1 for unlimited.</p>
					</div>

					<div class="form-row">
						<label class="form-label" for="bt-autocomplete-max-tokens">Max output tokens</label>
						<input
							id="bt-autocomplete-max-tokens"
							class="form-input form-input-narrow"
							type="number"
							min="1"
							max="4096"
							bind:value={autocompleteMaxOutputTokens}
						/>
					</div>
				</div>

				<div class="form-row">
					<label class="form-label" for="bt-autocomplete-prompt"
						>Autocomplete generation prompt</label
					>
					<textarea
						id="bt-autocomplete-prompt"
						class="form-textarea"
						rows="5"
						placeholder="Custom prompt for autocomplete continuations..."
						bind:value={autocompleteGenerationPrompt}></textarea>
					<p class="form-hint">
						Override the default system prompt used for autocomplete. Leave empty to use the
						built-in prompt.
					</p>
				</div>
			</div>

			<div class="form-section">
				<h4 class="form-section-title">Image prompt generation</h4>

				<div class="form-row">
					<label class="form-label" for="bt-image-prompt">Image prompt generation prompt</label>
					<textarea
						id="bt-image-prompt"
						class="form-textarea"
						rows="5"
						placeholder="Custom prompt for transforming descriptions into image generation prompts..."
						bind:value={imagePromptGenerationPrompt}></textarea>
					<p class="form-hint">
						Override the default system prompt used for image prompt generation. Leave empty to use
						the built-in prompt.
					</p>
				</div>
			</div>

			<div class="form-section">
				<h4 class="form-section-title">Voice mode</h4>

				<div class="form-row">
					<label class="form-label" for="bt-voice-prompt">Voice mode system prompt</label>
					<textarea
						id="bt-voice-prompt"
						class="form-textarea"
						rows="5"
						placeholder="Custom system prompt for voice conversations..."
						bind:value={voiceModePromptOverride}></textarea>
					<p class="form-hint">
						When set, replaces the normal system prompt during voice conversations. Leave empty to
						use the standard chat system prompt in voice mode.
					</p>
				</div>
			</div>

			<div class="form-section">
				<h4 class="form-section-title">General parameters</h4>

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
						<label class="form-label" for="bt-default-max-tokens">Default max output tokens</label>
						<input
							id="bt-default-max-tokens"
							class="form-input form-input-narrow"
							type="number"
							min="1"
							max="4096"
							bind:value={defaultMaxOutputTokens}
						/>
						<p class="form-hint">Used for emoji reaction and image prompt tasks.</p>
					</div>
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
					disabled={!isDirty || saving || invalidSelection}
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

	.form-hint-info {
		color: var(--color-text-secondary);
		font-style: italic;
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
