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
	import {
		preferencesStore,
		type Verbosity,
		type Formality,
		type CodeStyle
	} from '#lib/stores/preferences.svelte.ts';
	import Spinner from './Spinner.svelte';
	import ConfirmDialog from './ConfirmDialog.svelte';

	let debounceTimer: ReturnType<typeof setTimeout> | undefined;
	let pendingUpdate: Record<string, unknown> | null = null;
	let showResetConfirm = $state(false);

	const prefs = $derived(preferencesStore.preferences);
	const charCount = $derived((prefs.customInstructions ?? '').length);
	const maxChars = $derived(prefs.maxCustomInstructionsLength);

	const saveStatusLabel = $derived.by(() => {
		if (preferencesStore.isSaving) return 'saving';
		if (preferencesStore.saveError) return 'error';
		if (preferencesStore.lastSavedAt) return 'saved';
		return null;
	});

	onMount(() => {
		if (!preferencesStore.loaded) {
			preferencesStore.load();
		}
		return () => {
			if (debounceTimer) {
				clearTimeout(debounceTimer);
				if (pendingUpdate) {
					preferencesStore.update(pendingUpdate);
					pendingUpdate = null;
				}
			}
		};
	});

	function scheduleUpdate(partial: Record<string, unknown>) {
		if (debounceTimer) clearTimeout(debounceTimer);
		pendingUpdate = partial;
		debounceTimer = setTimeout(() => {
			preferencesStore.update(partial);
			pendingUpdate = null;
		}, 500);
	}

	function handleInstructionsInput(e: Event) {
		const value = (e.target as HTMLTextAreaElement).value;
		scheduleUpdate({ customInstructions: value || null });
	}

	function handleVerbosityChange(value: Verbosity) {
		preferencesStore.update({ verbosity: value });
	}

	function handleFormalityChange(value: Formality) {
		preferencesStore.update({ formality: value });
	}

	function handleCodeStyleChange(value: CodeStyle) {
		preferencesStore.update({ codeStyle: value });
	}

	function handleLanguageInput(e: Event) {
		const value = (e.target as HTMLInputElement).value;
		scheduleUpdate({ preferredResponseLanguage: value || null });
	}

	function handleReset() {
		showResetConfirm = true;
	}

	function confirmReset() {
		showResetConfirm = false;
		preferencesStore.reset();
	}

	function cancelReset() {
		showResetConfirm = false;
	}
</script>

<div class="chat-settings">
	{#if preferencesStore.isLoading}
		<div class="loading-state" role="status">
			<Spinner size="md" />
		</div>
	{:else}
		{#if saveStatusLabel}
			<div class="save-status" role="status" aria-live="polite">
				{#if saveStatusLabel === 'saving'}
					<Spinner size="sm" />
					<span>Saving...</span>
				{:else if saveStatusLabel === 'saved'}
					<svg
						width="14"
						height="14"
						viewBox="0 0 24 24"
						fill="none"
						stroke="currentColor"
						stroke-width="2"
						stroke-linecap="round"
						stroke-linejoin="round"
						aria-hidden="true"
						class="status-icon-success"
					>
						<polyline points="20 6 9 17 4 12" />
					</svg>
					<span>Saved</span>
				{:else if saveStatusLabel === 'error'}
					<svg
						width="14"
						height="14"
						viewBox="0 0 24 24"
						fill="none"
						stroke="currentColor"
						stroke-width="2"
						stroke-linecap="round"
						stroke-linejoin="round"
						aria-hidden="true"
						class="status-icon-error"
					>
						<circle cx="12" cy="12" r="10" /><line x1="15" y1="9" x2="9" y2="15" /><line
							x1="9"
							y1="9"
							x2="15"
							y2="15"
						/>
					</svg>
					<span>{preferencesStore.saveError}</span>
				{/if}
			</div>
		{/if}

		<fieldset class="settings-section">
			<legend class="section-label">Custom instructions</legend>
			<p class="section-description">
				Tell the AI about your preferences, role, or how it should respond.
			</p>
			<div class="textarea-wrapper">
				<textarea
					class="instructions-textarea"
					placeholder="Tell the AI about your preferences..."
					value={prefs.customInstructions ?? ''}
					maxlength={maxChars}
					oninput={handleInstructionsInput}
					rows={4}
					aria-label="Custom instructions"></textarea>
				<span class="char-counter" class:near-limit={charCount > maxChars * 0.9}
					>{charCount} / {maxChars}</span
				>
			</div>
		</fieldset>

		<fieldset class="settings-section">
			<legend class="section-label">Verbosity</legend>
			<p class="section-description">How detailed should responses be?</p>
			<div class="radio-group" role="radiogroup" aria-label="Verbosity">
				{#each [{ value: 'CONCISE', label: 'Concise', desc: 'Short, to-the-point responses' }, { value: 'BALANCED', label: 'Balanced', desc: 'Default level of detail' }, { value: 'DETAILED', label: 'Detailed', desc: 'Thorough explanations and examples' }] as option (option.value)}
					<label class="radio-option" class:selected={prefs.verbosity === option.value}>
						<input
							type="radio"
							name="verbosity"
							value={option.value}
							checked={prefs.verbosity === option.value}
							onchange={() => handleVerbosityChange(option.value as Verbosity)}
						/>
						<span class="radio-indicator"></span>
						<span class="radio-content">
							<span class="radio-label">{option.label}</span>
							<span class="radio-desc">{option.desc}</span>
						</span>
					</label>
				{/each}
			</div>
		</fieldset>

		<fieldset class="settings-section">
			<legend class="section-label">Formality</legend>
			<p class="section-description">What tone should the AI use?</p>
			<div class="radio-group" role="radiogroup" aria-label="Formality">
				{#each [{ value: 'CASUAL', label: 'Casual', desc: 'Conversational and friendly' }, { value: 'NEUTRAL', label: 'Neutral', desc: 'Default natural tone' }, { value: 'FORMAL', label: 'Formal', desc: 'Professional and structured' }] as option (option.value)}
					<label class="radio-option" class:selected={prefs.formality === option.value}>
						<input
							type="radio"
							name="formality"
							value={option.value}
							checked={prefs.formality === option.value}
							onchange={() => handleFormalityChange(option.value as Formality)}
						/>
						<span class="radio-indicator"></span>
						<span class="radio-content">
							<span class="radio-label">{option.label}</span>
							<span class="radio-desc">{option.desc}</span>
						</span>
					</label>
				{/each}
			</div>
		</fieldset>

		<fieldset class="settings-section">
			<legend class="section-label">Code style</legend>
			<p class="section-description">How should code responses be formatted?</p>
			<div class="radio-group" role="radiogroup" aria-label="Code style">
				{#each [{ value: 'MINIMAL', label: 'Minimal', desc: 'Omit comments unless requested' }, { value: 'STANDARD', label: 'Standard', desc: 'Default code formatting' }, { value: 'VERBOSE', label: 'Verbose', desc: 'Include thorough comments' }] as option (option.value)}
					<label class="radio-option" class:selected={prefs.codeStyle === option.value}>
						<input
							type="radio"
							name="codeStyle"
							value={option.value}
							checked={prefs.codeStyle === option.value}
							onchange={() => handleCodeStyleChange(option.value as CodeStyle)}
						/>
						<span class="radio-indicator"></span>
						<span class="radio-content">
							<span class="radio-label">{option.label}</span>
							<span class="radio-desc">{option.desc}</span>
						</span>
					</label>
				{/each}
			</div>
		</fieldset>

		<fieldset class="settings-section">
			<legend class="section-label">Response language</legend>
			<p class="section-description">Preferred language for AI responses (IETF tag).</p>
			<input
				type="text"
				class="language-input"
				placeholder="e.g., en, ru, de"
				value={prefs.preferredResponseLanguage ?? ''}
				oninput={handleLanguageInput}
				aria-label="Response language"
			/>
		</fieldset>

		<div class="reset-section">
			<button type="button" class="reset-link" onclick={handleReset}>Reset to defaults</button>
		</div>
	{/if}
</div>

<ConfirmDialog
	open={showResetConfirm}
	title="Reset preferences"
	message="This will reset all chat preferences to their default values. This action cannot be undone."
	confirmLabel="Reset"
	variant="destructive"
	onconfirm={confirmReset}
	oncancel={cancelReset}
/>

<style>
	.chat-settings {
		display: flex;
		flex-direction: column;
		gap: var(--space-6);
	}

	.loading-state {
		display: flex;
		justify-content: center;
		padding: var(--space-8) 0;
	}

	.save-status {
		display: flex;
		align-items: center;
		gap: var(--space-1_5);
		font-size: var(--font-size-xs);
		color: var(--color-text-tertiary);
	}

	.status-icon-success {
		color: var(--color-feedback-success-fg);
	}

	.status-icon-error {
		color: var(--color-feedback-error-fg);
	}

	.save-status:has(.status-icon-error) span {
		color: var(--color-feedback-error-fg);
	}

	.settings-section {
		border: none;
		padding: 0;
		margin: 0;
		display: flex;
		flex-direction: column;
		gap: var(--space-2);
	}

	.section-label {
		font-size: var(--font-size-sm);
		font-weight: var(--font-weight-semibold);
		color: var(--color-text-primary);
		padding: 0;
	}

	.section-description {
		font-size: var(--font-size-xs);
		color: var(--color-text-tertiary);
		margin: 0;
		line-height: var(--leading-relaxed);
	}

	.textarea-wrapper {
		position: relative;
	}

	.instructions-textarea {
		width: 100%;
		min-height: 6rem;
		padding: var(--space-3);
		border: 1px solid var(--color-border-default);
		border-radius: var(--radius-md);
		background: var(--color-surface);
		color: var(--color-text-primary);
		font-family: var(--font-sans);
		font-size: var(--font-size-sm);
		line-height: var(--leading-relaxed);
		resize: vertical;
	}

	.instructions-textarea::placeholder {
		color: var(--color-text-disabled);
	}

	.instructions-textarea:focus {
		outline: none;
		border-color: var(--color-border-focus);
		box-shadow: 0 0 0 1px var(--color-border-focus);
	}

	.char-counter {
		display: block;
		text-align: right;
		font-size: var(--font-size-xs);
		color: var(--color-text-tertiary);
		margin-top: var(--space-1);
		font-variant-numeric: tabular-nums;
	}

	.char-counter.near-limit {
		color: var(--color-feedback-warning-fg);
	}

	.radio-group {
		display: flex;
		flex-direction: column;
		gap: var(--space-1_5);
	}

	.radio-option {
		display: flex;
		align-items: flex-start;
		gap: var(--space-3);
		padding: var(--space-2_5) var(--space-3);
		border: 1px solid var(--color-border-subtle);
		border-radius: var(--radius-md);
		cursor: pointer;
		transition:
			border-color var(--duration-fast) var(--ease-out),
			background-color var(--duration-fast) var(--ease-out);
	}

	.radio-option:hover {
		border-color: var(--color-border-default);
		background: var(--color-state-hover-bg);
	}

	.radio-option.selected {
		border-color: var(--color-accent);
		background: var(--color-accent-subtle-bg);
	}

	.radio-option input[type='radio'] {
		position: absolute;
		width: 1px;
		height: 1px;
		padding: 0;
		margin: -1px;
		overflow: hidden;
		clip: rect(0, 0, 0, 0);
		white-space: nowrap;
		border: 0;
	}

	.radio-option:has(input:focus-visible) {
		outline: 2px solid var(--color-border-focus);
		outline-offset: 2px;
	}

	.radio-indicator {
		flex-shrink: 0;
		width: var(--space-4);
		height: var(--space-4);
		border-radius: var(--radius-full);
		border: 2px solid var(--color-border-default);
		margin-top: var(--space-0_5);
		position: relative;
		transition:
			border-color var(--duration-fast) var(--ease-out),
			background-color var(--duration-fast) var(--ease-out);
	}

	.radio-option.selected .radio-indicator {
		border-color: var(--color-accent);
	}

	.radio-option.selected .radio-indicator::after {
		content: '';
		position: absolute;
		top: 3px;
		left: 3px;
		width: calc(var(--space-4) - 10px);
		height: calc(var(--space-4) - 10px);
		border-radius: var(--radius-full);
		background: var(--color-accent);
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
	}

	.language-input {
		max-width: 200px;
		padding: var(--space-2) var(--space-3);
		border: 1px solid var(--color-border-default);
		border-radius: var(--radius-md);
		background: var(--color-surface);
		color: var(--color-text-primary);
		font-family: var(--font-sans);
		font-size: var(--font-size-sm);
	}

	.language-input::placeholder {
		color: var(--color-text-disabled);
	}

	.language-input:focus {
		outline: none;
		border-color: var(--color-border-focus);
		box-shadow: 0 0 0 1px var(--color-border-focus);
	}

	.reset-section {
		padding-top: var(--space-4);
		border-top: 1px solid var(--color-border-subtle);
	}

	.reset-link {
		border: none;
		background: none;
		font-family: var(--font-sans);
		font-size: var(--font-size-sm);
		color: var(--color-interactive-destructive);
		cursor: pointer;
		padding: var(--space-1) var(--space-2);
	}

	.reset-link:hover {
		text-decoration: underline;
	}

	.reset-link:focus-visible {
		outline: 2px solid var(--color-border-focus);
		outline-offset: 2px;
	}

	@media (prefers-reduced-motion: reduce) {
		.radio-option,
		.radio-indicator {
			transition: none;
		}
	}
</style>
