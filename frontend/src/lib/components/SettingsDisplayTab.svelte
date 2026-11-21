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
	import SettingsRadioGroup from './SettingsRadioGroup.svelte';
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
	<section class="settings-section">
		<h2 class="section-label">Theme</h2>
		<p class="section-description">Choose the visual appearance of the interface.</p>
		<SettingsRadioGroup
			name="theme"
			label="Theme"
			value={themeStore.preference}
			options={[
				{ value: 'light', label: 'Light', desc: 'Bright interface for well-lit environments' },
				{ value: 'dark', label: 'Dark', desc: 'Reduced brightness for low-light use' },
				{ value: 'system', label: 'System', desc: 'Follow your operating system setting' }
			]}
			onchange={(value) => handleThemeChange(value as ThemePreference)}
		/>
	</section>

	<section class="settings-section">
		<h2 class="section-label">Timestamp format</h2>
		<p class="section-description">How timestamps are displayed throughout the interface.</p>
		<SettingsRadioGroup
			name="timestampFormat"
			label="Timestamp format"
			value={displaySettingsStore.timestampFormat}
			options={[
				{ value: 'relative', label: 'Relative', desc: 'e.g., "5 minutes ago", "yesterday"' },
				{ value: 'absolute', label: 'Absolute', desc: 'Full date and time in your locale' }
			]}
			onchange={(value) => handleTimestampChange(value as TimestampFormat)}
		/>
		<p class="preview-text" role="status" aria-live="polite">
			Preview: <time datetime={previewDate.toISOString()}>{timestampPreview}</time>
		</p>
	</section>

	<section class="settings-section">
		<h2 class="section-label">Sidebar default</h2>
		<p class="section-description">Initial sidebar state on desktop when starting a new session.</p>
		<SettingsRadioGroup
			name="sidebarDefault"
			label="Sidebar default"
			value={displaySettingsStore.sidebarDefault}
			options={[
				{
					value: 'expanded',
					label: 'Expanded',
					desc: 'Sidebar opens automatically on wide screens'
				},
				{ value: 'collapsed', label: 'Collapsed', desc: 'Sidebar starts closed, open manually' }
			]}
			onchange={(value) => handleSidebarChange(value as SidebarDefault)}
		/>
		<p class="note-text">You can always toggle the sidebar during a session.</p>
	</section>

	<section class="settings-section">
		<h2 class="section-label">Setup</h2>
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
	</section>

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
		min-width: 0;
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
		line-height: var(--line-height-relaxed);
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
