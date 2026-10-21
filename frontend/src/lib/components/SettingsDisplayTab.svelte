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
	import { themeStore, type ThemePreference } from '#lib/theme/store.svelte.ts';
	import {
		displaySettingsStore,
		type TimestampFormat,
		type SidebarDefault
	} from '#lib/stores/displaySettings.svelte.ts';
	import { formatTimestamp } from '#lib/utils/time.ts';
	import { goto } from '$app/navigation';
	import { onboardingStore } from '#lib/onboarding/store.svelte.ts';
	import ConfirmDialog from './ConfirmDialog.svelte';
	import Button from './Button.svelte';

	let showResetConfirm = $state(false);

	const previewDate = new Date(Date.now() - 5 * 60 * 1000);
	const timestampPreview = $derived(
		formatTimestamp(previewDate, displaySettingsStore.timestampFormat)
	);

	function handleThemeChange(value: ThemePreference) {
		themeStore.setTheme(value);
	}

	function handleTimestampChange(value: TimestampFormat) {
		displaySettingsStore.setTimestampFormat(value);
	}

	function handleSidebarChange(value: SidebarDefault) {
		displaySettingsStore.setSidebarDefault(value);
	}

	function handleReset() {
		showResetConfirm = true;
	}

	function confirmReset() {
		showResetConfirm = false;
		themeStore.setTheme('system');
		displaySettingsStore.setTimestampFormat('relative');
		displaySettingsStore.setSidebarDefault('expanded');
	}

	function cancelReset() {
		showResetConfirm = false;
	}
</script>

<div class="display-settings">
	<fieldset class="settings-section">
		<legend class="section-label">Theme</legend>
		<p class="section-description">Choose the visual appearance of the interface.</p>
		<div class="radio-group" role="radiogroup" aria-label="Theme">
			{#each [{ value: 'light', label: 'Light', desc: 'Bright interface for well-lit environments' }, { value: 'dark', label: 'Dark', desc: 'Reduced brightness for low-light use' }, { value: 'system', label: 'System', desc: 'Follow your operating system setting' }] as option (option.value)}
				<label class="radio-option" class:selected={themeStore.preference === option.value}>
					<input
						type="radio"
						name="theme"
						value={option.value}
						checked={themeStore.preference === option.value}
						onchange={() => handleThemeChange(option.value as ThemePreference)}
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
		<legend class="section-label">Timestamp format</legend>
		<p class="section-description">How timestamps are displayed throughout the interface.</p>
		<div class="radio-group" role="radiogroup" aria-label="Timestamp format">
			{#each [{ value: 'relative', label: 'Relative', desc: 'e.g., "5 minutes ago", "yesterday"' }, { value: 'absolute', label: 'Absolute', desc: 'Full date and time in your locale' }] as option (option.value)}
				<label
					class="radio-option"
					class:selected={displaySettingsStore.timestampFormat === option.value}
				>
					<input
						type="radio"
						name="timestampFormat"
						value={option.value}
						checked={displaySettingsStore.timestampFormat === option.value}
						onchange={() => handleTimestampChange(option.value as TimestampFormat)}
					/>
					<span class="radio-indicator"></span>
					<span class="radio-content">
						<span class="radio-label">{option.label}</span>
						<span class="radio-desc">{option.desc}</span>
					</span>
				</label>
			{/each}
		</div>
		<p class="preview-text" role="status" aria-live="polite">
			Preview: <time datetime={previewDate.toISOString()}>{timestampPreview}</time>
		</p>
	</fieldset>

	<fieldset class="settings-section">
		<legend class="section-label">Sidebar default</legend>
		<p class="section-description">Initial sidebar state on desktop when starting a new session.</p>
		<div class="radio-group" role="radiogroup" aria-label="Sidebar default">
			{#each [{ value: 'expanded', label: 'Expanded', desc: 'Sidebar opens automatically on wide screens' }, { value: 'collapsed', label: 'Collapsed', desc: 'Sidebar starts closed, open manually' }] as option (option.value)}
				<label
					class="radio-option"
					class:selected={displaySettingsStore.sidebarDefault === option.value}
				>
					<input
						type="radio"
						name="sidebarDefault"
						value={option.value}
						checked={displaySettingsStore.sidebarDefault === option.value}
						onchange={() => handleSidebarChange(option.value as SidebarDefault)}
					/>
					<span class="radio-indicator"></span>
					<span class="radio-content">
						<span class="radio-label">{option.label}</span>
						<span class="radio-desc">{option.desc}</span>
					</span>
				</label>
			{/each}
		</div>
		<p class="note-text">You can always toggle the sidebar during a session.</p>
	</fieldset>

	<fieldset class="settings-section">
		<legend class="section-label">Setup</legend>
		<p class="section-description">Restart the initial setup wizard to review key settings.</p>
		<div class="setup-action">
			<Button
				variant="secondary"
				size="sm"
				onclick={() => {
					onboardingStore.restartOnboarding();
					goto('/');
				}}
			>
				Restart onboarding
			</Button>
		</div>
	</fieldset>

	<div class="reset-section">
		<button type="button" class="reset-link" onclick={handleReset}>Reset to defaults</button>
	</div>
</div>

<ConfirmDialog
	open={showResetConfirm}
	title="Reset display settings"
	message="This will reset theme, timestamp format, and sidebar default to their original values. This action cannot be undone."
	confirmLabel="Reset"
	variant="destructive"
	onconfirm={confirmReset}
	oncancel={cancelReset}
/>

<style>
	.display-settings {
		display: flex;
		flex-direction: column;
		gap: var(--space-6);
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
		line-height: var(--line-height-relaxed);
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

	.preview-text {
		font-size: var(--font-size-xs);
		color: var(--color-text-secondary);
		margin: 0;
		padding: var(--space-2) var(--space-3);
		background: var(--color-surface-sunken);
		border-radius: var(--radius-md);
		font-family: var(--font-mono);
	}

	.note-text {
		font-size: var(--font-size-xs);
		color: var(--color-text-tertiary);
		margin: 0;
		font-style: italic;
	}

	.setup-action {
		padding-top: var(--space-1);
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
