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

	import { onMount } from 'svelte';
	import { toast } from 'svelte-sonner';
	import { adminApi } from '#lib/admin/api.ts';
	import { HttpError } from '#lib/api/types.ts';
	import type { SystemPromptCascadeConfig } from '#lib/admin/types.ts';
	import Spinner from '../Spinner.svelte';
	import Button from '../Button.svelte';

	const CONFIG_KEY = 'llm.system-prompt';

	const DEFAULTS: SystemPromptCascadeConfig = {
		default: undefined,
		threadOverrideMode: 'append'
	};

	let loading = $state(true);
	let saving = $state(false);
	let loadError = $state('');

	let policy = $state('');
	let defaultPrompt = $state('');
	let overrideMode = $state<'replace' | 'append'>('replace');

	let serverSnapshot = $state('');

	const currentSnapshot = $derived(JSON.stringify({ policy, defaultPrompt, overrideMode }));

	const isDirty = $derived(currentSnapshot !== serverSnapshot);

	const charCount = $derived(defaultPrompt.length);
	const MAX_CHARS = 32768;

	let builtins = $state<import('#lib/admin/api.ts').PromptDefaults>();
	onMount(() => {
		void adminApi
			.promptDefaults?.()
			.then((v) => (builtins = v))
			.catch(() => toast.error('Cannot load prompt defaults'));
		loadConfig();
	});

	async function loadConfig() {
		version = 'absent';
		loading = true;
		loadError = '';
		try {
			const entry = await adminApi.getConfig<SystemPromptCascadeConfig>(CONFIG_KEY);
			version = entry.version ?? 'absent';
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

	function applyValues(cfg: SystemPromptCascadeConfig) {
		policy = cfg.policy ?? '';
		defaultPrompt = cfg.default ?? '';
		overrideMode = cfg.threadOverrideMode === 'append' ? 'append' : 'replace';
		serverSnapshot = JSON.stringify({ policy, defaultPrompt, overrideMode });
	}

	function resetToDefaults() {
		defaultPrompt = '';
		overrideMode = 'append';
	}

	async function handleSave(expectedVersion = version) {
		if (!isDirty || saving) return;
		saving = true;
		try {
			const value: SystemPromptCascadeConfig = {
				threadOverrideMode: overrideMode
			};
			value.policy = policy.trim();
			{
				value.default = defaultPrompt.trim();
			}
			const entry = await adminApi.writeConfig<SystemPromptCascadeConfig>(CONFIG_KEY, {
				expectedVersion,
				value
			});
			version = entry.version ?? 'absent';
			applyValues(entry.value);
			toast.success('System prompt configuration saved');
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
		<div class="error-state" role="alert">
			<p class="error-text">{loadError}</p>
			<Button variant="secondary" size="sm" onclick={loadConfig}>Retry</Button>
		</div>
	{:else}
		<ConfigHistory
			section={CONFIG_KEY}
			dirty={isDirty || saving}
			reload={loadConfig}
			saveReviewed={handleSave}
			{version}
		/>
		<div inert={saving} class="config-form">
			<div class="form-section">
				<h4 class="form-section-title">Organization instructions</h4>

				{#if builtins}<details class="form-hint">
						<summary>Platform instructions · always active in chat</summary>
						<div class="reference">
							<p>{builtins.core}</p>
							<p>{builtins.behavior}</p>
						</div>
					</details>{/if}
				<div class="form-row">
					<label class="form-label" for="sp-policy">Required organization policy</label><textarea
						id="sp-policy"
						class="form-textarea"
						rows="3"
						maxlength={MAX_CHARS}
						bind:value={policy}></textarea>
					<p class="form-hint">Retained in both modes for interactive conversations.</p>
				</div>
				<div class="form-row">
					<label class="form-label" for="sp-default-prompt">Default system instructions</label>
					<textarea
						id="sp-default-prompt"
						class="form-textarea"
						rows="6"
						maxlength={MAX_CHARS}
						placeholder="Custom system instructions applied to all conversations in this tenant..."
						aria-describedby="sp-default-prompt-hint"
						bind:value={defaultPrompt}></textarea>
					<div class="form-row-meta">
						<p id="sp-default-prompt-hint" class="form-hint">
							Optional behavior inherited by conversations.
						</p>
						<span class="char-count" class:near-limit={charCount > MAX_CHARS * 0.9}>
							{charCount.toLocaleString()} / {MAX_CHARS.toLocaleString()}
						</span>
					</div>
				</div>
			</div>

			<div class="form-section">
				<h4 class="form-section-title">Conversation instructions</h4>

				<div class="form-row">
					<fieldset class="mode-fieldset">
						<legend class="form-label">Override mode</legend>
						<label class="radio-option">
							<input
								type="radio"
								name="override-mode"
								value="replace"
								bind:group={overrideMode}
								aria-describedby="mode-replace-desc"
							/>
							<div class="radio-content">
								<span class="radio-label">Replace</span>
								<span id="mode-replace-desc" class="radio-desc">
									Conversation instructions replace optional organization, model, personal and
									project instructions. Platform rules and required policy remain.</span
								>
							</div>
						</label>
						<label class="radio-option">
							<input
								type="radio"
								name="override-mode"
								value="append"
								bind:group={overrideMode}
								aria-describedby="mode-append-desc"
							/>
							<div class="radio-content">
								<span class="radio-label">Append</span>
								<span id="mode-append-desc" class="radio-desc">
									Keep inherited instructions alongside conversation instructions.</span
								>
							</div>
						</label>
					</fieldset>
				</div>
			</div>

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

	.form-row-meta {
		display: flex;
		justify-content: space-between;
		align-items: flex-start;
		gap: var(--space-3);
	}

	.char-count {
		font-size: var(--font-size-xs);
		color: var(--color-text-tertiary);
		font-variant-numeric: tabular-nums;
		white-space: nowrap;
		flex-shrink: 0;
	}

	.char-count.near-limit {
		color: var(--color-feedback-warning-fg);
	}

	.form-textarea {
		padding: var(--space-2) var(--space-3);
		border: 1px solid var(--color-border-default);
		border-radius: var(--radius-md);
		background: var(--color-surface-elevated);
		color: var(--color-text-primary);
		font-family: var(--font-sans);
		font-size: var(--font-size-sm);
		line-height: 1.5;
		resize: vertical;
		min-height: 5rem;
		max-height: 60dvh;
	}

	.form-textarea:focus {
		outline: none;
		border-color: var(--color-border-focus);
		box-shadow: 0 0 0 1px var(--color-border-focus);
	}

	.form-textarea::placeholder {
		color: var(--color-text-disabled);
	}

	.mode-fieldset {
		border: none;
		padding: 0;
		margin: 0;
		display: flex;
		flex-direction: column;
		gap: var(--space-2);
	}

	.mode-fieldset legend {
		padding: 0;
		margin-bottom: var(--space-1);
	}

	.radio-option {
		display: flex;
		align-items: flex-start;
		gap: var(--space-2);
		padding: var(--space-2) var(--space-3);
		border: 1px solid var(--color-border-subtle);
		border-radius: var(--radius-md);
		cursor: pointer;
		transition: border-color var(--duration-fast) var(--ease-out);
	}

	.radio-option:hover {
		border-color: var(--color-border-default);
	}

	.radio-option:has(input:checked) {
		border-color: var(--color-border-focus);
		background: var(--color-state-hover-bg);
	}

	.radio-option input[type='radio'] {
		margin-top: 2px;
		flex-shrink: 0;
	}

	.radio-content {
		display: flex;
		flex-direction: column;
		gap: var(--space-0_5);
	}

	.radio-label {
		font-size: var(--font-size-sm);
		font-weight: var(--font-weight-medium);
		color: var(--color-text-primary);
	}

	.radio-desc {
		font-size: var(--font-size-xs);
		color: var(--color-text-tertiary);
		line-height: 1.4;
	}

	.form-actions {
		display: flex;
		justify-content: flex-end;
		gap: var(--space-2);
		padding-top: var(--space-2);
		border-top: 1px solid var(--color-border-subtle);
	}

	@media (prefers-reduced-motion: reduce) {
		.radio-option {
			transition: none;
		}
	}
	summary {
		cursor: pointer;
	}
	.reference {
		white-space: pre-wrap;
		padding: var(--space-3);
		background: var(--color-surface-sunken);
		max-height: min(40dvh, 22rem);
		overflow: auto;
		font-size: var(--font-size-sm);
		color: var(--color-text-secondary);
		margin-top: var(--space-2);
		border-radius: var(--radius-md);
	}
	.reference p + p {
		margin-top: var(--space-3);
	}
</style>
