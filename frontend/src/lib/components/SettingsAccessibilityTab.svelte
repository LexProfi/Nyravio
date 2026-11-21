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
	import { reducedMotionStore, type MotionPreference } from '#lib/stores/reducedMotion.svelte.ts';
	import { fontScaleStore, type FontScale } from '#lib/stores/fontScale.svelte.ts';
	import ConfirmDialog from './ConfirmDialog.svelte';
	import SettingsRadioGroup from './SettingsRadioGroup.svelte';

	let showResetConfirm = $state(false);

	const motionStatusText = $derived.by(() => {
		if (reducedMotionStore.preference === 'auto') {
			return reducedMotionStore.osPrefers
				? 'Your OS prefers reduced motion — animations are minimized.'
				: 'Your OS has no motion preference — animations are enabled.';
		}
		if (reducedMotionStore.preference === 'reduce') {
			return 'Animations are always minimized regardless of OS setting.';
		}
		return 'Animations are always enabled regardless of OS setting.';
	});

	function handleMotionChange(value: MotionPreference) {
		reducedMotionStore.setPreference(value);
	}

	function handleFontScaleChange(value: FontScale) {
		fontScaleStore.setScale(value);
	}

	function handleReset() {
		showResetConfirm = true;
	}

	function confirmReset() {
		showResetConfirm = false;
		reducedMotionStore.setPreference('auto');
		fontScaleStore.setScale('medium');
	}

	function cancelReset() {
		showResetConfirm = false;
	}
</script>

<div class="accessibility-settings">
	<section class="settings-section">
		<h2 class="section-label">Reduced motion</h2>
		<p class="section-description">
			Control whether animations and transitions are shown throughout the interface.
		</p>
		<SettingsRadioGroup
			name="reducedMotion"
			label="Reduced motion"
			value={reducedMotionStore.preference}
			options={[
				{ value: 'auto', label: 'Auto', desc: 'Follow your operating system preference' },
				{
					value: 'reduce',
					label: 'Always reduce',
					desc: 'Minimize all animations and transitions'
				},
				{ value: 'no-preference', label: 'Never reduce', desc: 'Keep all animations enabled' }
			]}
			onchange={(value) => handleMotionChange(value as MotionPreference)}
		/>
		<p class="status-text" role="status" aria-live="polite">{motionStatusText}</p>
	</section>

	<section class="settings-section">
		<h2 class="section-label">Font size</h2>
		<p class="section-description">
			Adjust the text size across the entire interface. This scales all elements proportionally.
		</p>
		<SettingsRadioGroup
			name="fontScale"
			label="Font size"
			value={fontScaleStore.scale}
			options={[
				{ value: 'small', label: 'Small', desc: '87.5% — compact view' },
				{ value: 'medium', label: 'Medium', desc: '100% — default size' },
				{ value: 'large', label: 'Large', desc: '125% — increased readability' },
				{ value: 'extra-large', label: 'Extra large', desc: '150% — maximum readability' }
			]}
			onchange={(value) => handleFontScaleChange(value as FontScale)}
		/>
		<p class="note-text">
			Font size changes take effect immediately and affect the entire application interface.
		</p>
	</section>

	<div class="reset-section">
		<button type="button" class="reset-link" onclick={handleReset}>Reset to defaults</button>
	</div>
</div>

<ConfirmDialog
	open={showResetConfirm}
	title="Reset accessibility settings"
	message="This will reset reduced motion and font size to their default values. This action cannot be undone."
	confirmLabel="Reset"
	variant="destructive"
	onconfirm={confirmReset}
	oncancel={cancelReset}
/>

<style>
	.accessibility-settings {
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

	.status-text {
		font-size: var(--font-size-xs);
		color: var(--color-text-secondary);
		margin: 0;
		padding: var(--space-2) var(--space-3);
		background: var(--color-surface-sunken);
		border-radius: var(--radius-md);
	}

	.note-text {
		font-size: var(--font-size-xs);
		color: var(--color-text-tertiary);
		margin: 0;
		font-style: italic;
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
