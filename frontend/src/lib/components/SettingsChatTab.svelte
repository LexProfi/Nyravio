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
		type CodeStyle,
		type SendBehavior,
		type MessageFontSize,
		type CodeBlockTheme,
		type ThinkingBlockDefault
	} from '#lib/stores/preferences.svelte.ts';
	import { modelStore } from '#lib/model/store.svelte.ts';
	import Spinner from './Spinner.svelte';
	import ConfirmDialog from './ConfirmDialog.svelte';
	import SettingsRadioGroup from './SettingsRadioGroup.svelte';

	let debounceTimer: ReturnType<typeof setTimeout> | undefined;
	let pendingUpdate: Record<string, unknown> | null = null;
	let showResetConfirm = $state(false);

	const VERBOSITY_OPTIONS = [
		{ value: 'CONCISE', label: 'Concise', desc: 'Short, to-the-point responses' },
		{ value: 'BALANCED', label: 'Balanced', desc: 'Default level of detail' },
		{ value: 'DETAILED', label: 'Detailed', desc: 'Thorough explanations and examples' }
	];

	const FORMALITY_OPTIONS = [
		{ value: 'CASUAL', label: 'Casual', desc: 'Conversational and friendly' },
		{ value: 'NEUTRAL', label: 'Neutral', desc: 'Default natural tone' },
		{ value: 'FORMAL', label: 'Formal', desc: 'Professional and structured' }
	];

	const CODE_STYLE_OPTIONS = [
		{ value: 'MINIMAL', label: 'Minimal', desc: 'Omit comments unless requested' },
		{ value: 'STANDARD', label: 'Standard', desc: 'Default code formatting' },
		{ value: 'VERBOSE', label: 'Verbose', desc: 'Include thorough comments' }
	];

	const SEND_BEHAVIOR_OPTIONS = [
		{
			value: 'ENTER_SENDS',
			label: 'Enter sends',
			desc: 'Press Enter to send, Shift+Enter for new line'
		},
		{
			value: 'MODIFIER_SENDS',
			label: 'Modifier sends',
			desc: 'Press Ctrl+Enter (⌘+Enter on Mac) to send'
		}
	];

	const MESSAGE_FONT_SIZE_OPTIONS = [
		{ value: 'SMALL', label: 'Small', desc: 'Compact text for more content on screen' },
		{ value: 'MEDIUM', label: 'Medium', desc: 'Default reading size' },
		{ value: 'LARGE', label: 'Large', desc: 'Larger text for easier reading' }
	];

	const CODE_BLOCK_THEME_OPTIONS = [
		{ value: 'LIGHT', label: 'Light', desc: 'Light background syntax highlighting' },
		{ value: 'DARK', label: 'Dark', desc: 'Dark background syntax highlighting' },
		{ value: 'AUTO', label: 'Auto', desc: 'Match the current interface theme' }
	];

	const THINKING_BLOCK_OPTIONS = [
		{
			value: 'AUTO_COLLAPSE',
			label: 'Auto-collapse',
			desc: 'Collapse after streaming completes'
		},
		{
			value: 'ALWAYS_EXPANDED',
			label: 'Always expanded',
			desc: 'Keep reasoning visible at all times'
		},
		{
			value: 'ALWAYS_COLLAPSED',
			label: 'Always collapsed',
			desc: 'Always hide reasoning content'
		}
	];

	const prefs = $derived(preferencesStore.preferences);
	const charCount = $derived((prefs.customInstructions ?? '').length);
	const maxChars = $derived(prefs.maxCustomInstructionsLength);

	// Save status is read directly from the store in the template
	// (matching the SettingsNotificationsTab pattern) to avoid an
	// intermediate $derived.by value that re-triggers the {#if} block
	// hierarchy when isSaving flips during an async update.

	onMount(() => {
		if (!preferencesStore.loaded) {
			void preferencesStore.load();
		}
		return () => {
			if (debounceTimer) {
				clearTimeout(debounceTimer);
				if (pendingUpdate) {
					void preferencesStore.update(pendingUpdate);
					pendingUpdate = null;
				}
			}
		};
	});

	function scheduleUpdate(partial: Record<string, unknown>) {
		if (debounceTimer) clearTimeout(debounceTimer);
		pendingUpdate = partial;
		debounceTimer = setTimeout(() => {
			void preferencesStore.update(partial);
			pendingUpdate = null;
		}, 500);
	}

	function handleInstructionsInput(e: Event) {
		const value = (e.target as HTMLTextAreaElement).value;
		scheduleUpdate({ customInstructions: value || null });
	}

	function handleVerbosityChange(value: Verbosity) {
		void preferencesStore.update({ verbosity: value });
	}

	function handleFormalityChange(value: Formality) {
		void preferencesStore.update({ formality: value });
	}

	function handleCodeStyleChange(value: CodeStyle) {
		void preferencesStore.update({ codeStyle: value });
	}

	function handleLanguageInput(e: Event) {
		const value = (e.target as HTMLInputElement).value;
		scheduleUpdate({ preferredResponseLanguage: value || null });
	}

	function handleAutoRoutingChange(e: Event) {
		const checked = (e.target as HTMLInputElement).checked;
		modelStore.setAutoRouting(checked);
		void preferencesStore.update({ autoRoutingEnabled: checked });
	}

	function handleClearDefault() {
		modelStore.clearPersonalDefault();
		void preferencesStore.update({ personalDefaultModelId: null });
	}

	function handleSendBehaviorChange(value: SendBehavior) {
		void preferencesStore.update({ sendBehavior: value });
	}

	function handleMessageFontSizeChange(value: MessageFontSize) {
		void preferencesStore.update({ messageFontSize: value });
	}

	function handleCodeBlockThemeChange(value: CodeBlockTheme) {
		void preferencesStore.update({ codeBlockTheme: value });
	}

	function handleThinkingBlockDefaultChange(value: ThinkingBlockDefault) {
		void preferencesStore.update({ thinkingBlockDefault: value });
	}

	function handleAutoTitleChange(e: Event) {
		const checked = (e.target as HTMLInputElement).checked;
		void preferencesStore.update({ autoTitleEnabled: checked });
	}

	function handleAutoScrollChange(e: Event) {
		const checked = (e.target as HTMLInputElement).checked;
		void preferencesStore.update({ autoScrollEnabled: checked });
	}

	function handleNotificationSoundChange(e: Event) {
		const checked = (e.target as HTMLInputElement).checked;
		void preferencesStore.update({ notificationSound: checked });
	}

	function handleReset() {
		showResetConfirm = true;
	}

	function confirmReset() {
		showResetConfirm = false;
		void preferencesStore.reset();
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
		{#if preferencesStore.isSaving}
			<div class="save-status" role="status" aria-live="polite">
				<Spinner size="sm" />
				<span>Saving...</span>
			</div>
		{:else if preferencesStore.saveError}
			<div class="save-status save-status-error" role="alert">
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
			</div>
		{:else if preferencesStore.lastSavedAt}
			<div class="save-status" role="status">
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
			</div>
		{/if}

		<section class="settings-section">
			<h2 class="section-label">Model selection</h2>
			<p class="section-description">Control how models are selected for new conversations.</p>
			<label class="toggle-row">
				<input
					type="checkbox"
					class="toggle-input"
					checked={modelStore.autoRoutingEnabled}
					onchange={handleAutoRoutingChange}
				/>
				<span class="toggle-switch"></span>
				<span class="toggle-content">
					<span class="toggle-label">Auto-routing</span>
					<span class="toggle-desc">Let the system pick the best model for each request</span>
				</span>
			</label>
			{#if !modelStore.autoRoutingEnabled}
				<div class="default-model-row">
					<span class="default-model-label">Personal default</span>
					{#if modelStore.personalDefaultModel}
						<span class="default-model-name">{modelStore.personalDefaultModel.displayName}</span>
						<button type="button" class="clear-default-btn" onclick={handleClearDefault}>
							Clear
						</button>
					{:else}
						<span class="default-model-none">None — using tenant default</span>
					{/if}
				</div>
			{/if}
		</section>

		<section class="settings-section">
			<h2 class="section-label">Custom instructions</h2>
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
		</section>

		<section class="settings-section">
			<h2 class="section-label">Verbosity</h2>
			<p class="section-description">How detailed should responses be?</p>
			<SettingsRadioGroup
				name="verbosity"
				label="Verbosity"
				value={prefs.verbosity ?? 'BALANCED'}
				options={VERBOSITY_OPTIONS}
				onchange={(value) => handleVerbosityChange(value as Verbosity)}
			/>
		</section>

		<section class="settings-section">
			<h2 class="section-label">Formality</h2>
			<p class="section-description">What tone should the AI use?</p>
			<SettingsRadioGroup
				name="formality"
				label="Formality"
				value={prefs.formality ?? 'NEUTRAL'}
				options={FORMALITY_OPTIONS}
				onchange={(value) => handleFormalityChange(value as Formality)}
			/>
		</section>

		<section class="settings-section">
			<h2 class="section-label">Code style</h2>
			<p class="section-description">How should code responses be formatted?</p>
			<SettingsRadioGroup
				name="codeStyle"
				label="Code style"
				value={prefs.codeStyle ?? 'STANDARD'}
				options={CODE_STYLE_OPTIONS}
				onchange={(value) => handleCodeStyleChange(value as CodeStyle)}
			/>
		</section>

		<section class="settings-section">
			<h2 class="section-label">Response language</h2>
			<p class="section-description">Preferred language for AI responses (IETF tag).</p>
			<input
				type="text"
				class="language-input"
				placeholder="e.g., en, ru, de"
				value={prefs.preferredResponseLanguage ?? ''}
				oninput={handleLanguageInput}
				aria-label="Response language"
			/>
		</section>

		<section class="settings-section">
			<h2 class="section-label">Send behavior</h2>
			<p class="section-description">How pressing Enter works in the message composer.</p>
			<SettingsRadioGroup
				name="sendBehavior"
				label="Send behavior"
				value={prefs.sendBehavior ?? 'ENTER_SENDS'}
				options={SEND_BEHAVIOR_OPTIONS}
				onchange={(value) => handleSendBehaviorChange(value as SendBehavior)}
			/>
		</section>

		<section class="settings-section">
			<h2 class="section-label">Message font size</h2>
			<p class="section-description">Text size in chat messages.</p>
			<SettingsRadioGroup
				name="messageFontSize"
				label="Message font size"
				value={prefs.messageFontSize ?? 'MEDIUM'}
				options={MESSAGE_FONT_SIZE_OPTIONS}
				onchange={(value) => handleMessageFontSizeChange(value as MessageFontSize)}
			/>
		</section>

		<section class="settings-section">
			<h2 class="section-label">Code block theme</h2>
			<p class="section-description">Syntax highlighting theme for code blocks.</p>
			<SettingsRadioGroup
				name="codeBlockTheme"
				label="Code block theme"
				value={prefs.codeBlockTheme ?? 'AUTO'}
				options={CODE_BLOCK_THEME_OPTIONS}
				onchange={(value) => handleCodeBlockThemeChange(value as CodeBlockTheme)}
			/>
		</section>

		<section class="settings-section">
			<h2 class="section-label">Thinking block display</h2>
			<p class="section-description">Default behavior for AI reasoning blocks.</p>
			<SettingsRadioGroup
				name="thinkingBlockDefault"
				label="Thinking block display"
				value={prefs.thinkingBlockDefault ?? 'AUTO_COLLAPSE'}
				options={THINKING_BLOCK_OPTIONS}
				onchange={(value) => handleThinkingBlockDefaultChange(value as ThinkingBlockDefault)}
			/>
		</section>

		<section class="settings-section">
			<h2 class="section-label">Chat behavior</h2>
			<p class="section-description">Configure automatic features in the chat experience.</p>
			<label class="toggle-row">
				<input
					type="checkbox"
					class="toggle-input"
					checked={prefs.autoTitleEnabled ?? true}
					onchange={handleAutoTitleChange}
				/>
				<span class="toggle-switch"></span>
				<span class="toggle-content">
					<span class="toggle-label">Auto-title conversations</span>
					<span class="toggle-desc">Automatically generate a title based on the first message</span>
				</span>
			</label>
			<label class="toggle-row">
				<input
					type="checkbox"
					class="toggle-input"
					checked={prefs.autoScrollEnabled ?? true}
					onchange={handleAutoScrollChange}
				/>
				<span class="toggle-switch"></span>
				<span class="toggle-content">
					<span class="toggle-label">Auto-scroll to new messages</span>
					<span class="toggle-desc">Automatically scroll down as new content streams in</span>
				</span>
			</label>
			<label class="toggle-row">
				<input
					type="checkbox"
					class="toggle-input"
					checked={prefs.notificationSound ?? false}
					onchange={handleNotificationSoundChange}
				/>
				<span class="toggle-switch"></span>
				<span class="toggle-content">
					<span class="toggle-label">Notification sound</span>
					<span class="toggle-desc">Play a sound when a response finishes generating</span>
				</span>
			</label>
		</section>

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
		min-width: 0;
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

	.save-status-error,
	.save-status-error span {
		color: var(--color-feedback-error-fg);
	}

	.settings-section {
		border: none;
		padding: 0;
		margin: 0;
		display: flex;
		flex-direction: column;
		min-width: 0;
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

	.toggle-row {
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

	.toggle-row:hover {
		border-color: var(--color-border-default);
		background: var(--color-state-hover-bg);
	}

	.toggle-input {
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

	.toggle-switch {
		flex-shrink: 0;
		position: relative;
		width: 36px;
		height: 20px;
		border-radius: var(--radius-full);
		background: var(--color-border-default);
		margin-top: var(--space-0_5);
		transition: background-color var(--duration-fast) var(--ease-out);
	}

	.toggle-switch::after {
		content: '';
		position: absolute;
		top: 2px;
		left: 2px;
		width: 16px;
		height: 16px;
		border-radius: var(--radius-full);
		background: white;
		transition: transform var(--duration-fast) var(--ease-out);
	}

	.toggle-input:checked + .toggle-switch {
		background: var(--color-accent-base);
	}

	.toggle-input:checked + .toggle-switch::after {
		transform: translateX(16px);
	}

	.toggle-row:has(.toggle-input:focus-visible) {
		outline: 2px solid var(--color-border-focus);
		outline-offset: 2px;
	}

	.toggle-content {
		display: flex;
		flex-direction: column;
		gap: var(--space-0_5);
	}

	.toggle-label {
		font-size: var(--font-size-sm);
		font-weight: var(--font-weight-medium);
		color: var(--color-text-primary);
	}

	.toggle-desc {
		font-size: var(--font-size-xs);
		color: var(--color-text-tertiary);
	}

	.default-model-row {
		display: flex;
		align-items: center;
		gap: var(--space-2);
		padding: var(--space-2) var(--space-3);
		font-size: var(--font-size-sm);
	}

	.default-model-label {
		color: var(--color-text-tertiary);
		flex-shrink: 0;
	}

	.default-model-name {
		color: var(--color-text-primary);
		font-weight: var(--font-weight-medium);
	}

	.default-model-none {
		color: var(--color-text-disabled);
		font-style: italic;
	}

	.clear-default-btn {
		border: none;
		background: none;
		font-family: var(--font-sans);
		font-size: var(--font-size-xs);
		color: var(--color-interactive-destructive);
		cursor: pointer;
		padding: var(--space-0_5) var(--space-1);
	}

	.clear-default-btn:hover {
		text-decoration: underline;
	}

	.clear-default-btn:focus-visible {
		outline: 2px solid var(--color-border-focus);
		outline-offset: 2px;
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
</style>
