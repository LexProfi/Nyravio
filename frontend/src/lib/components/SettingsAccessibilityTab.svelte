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
	<fieldset class="settings-section">
		<legend class="section-label">Reduced motion</legend>
		<p class="section-description">
			Control whether animations and transitions are shown throughout the interface.
		</p>
		<div class="radio-group" role="radiogroup" aria-label="Reduced motion">
			{#each [{ value: 'auto', label: 'Auto', desc: 'Follow your operating system preference' }, { value: 'reduce', label: 'Always reduce', desc: 'Minimize all animations and transitions' }, { value: 'no-preference', label: 'Never reduce', desc: 'Keep all animations enabled' }] as option (option.value)}
				<label class="radio-option" class:selected={reducedMotionStore.preference === option.value}>
					<input
						type="radio"
						name="reducedMotion"
						value={option.value}
						checked={reducedMotionStore.preference === option.value}
						onchange={() => handleMotionChange(option.value as MotionPreference)}
					/>
					<span class="radio-indicator"></span>
					<span class="radio-content">
						<span class="radio-label">{option.label}</span>
						<span class="radio-desc">{option.desc}</span>
					</span>
				</label>
			{/each}
		</div>
		<p class="status-text" role="status" aria-live="polite">{motionStatusText}</p>
	</fieldset>

	<fieldset class="settings-section">
		<legend class="section-label">Font size</legend>
		<p class="section-description">
			Adjust the text size across the entire interface. This scales all elements proportionally.
		</p>
		<div class="radio-group" role="radiogroup" aria-label="Font size">
			{#each [{ value: 'small', label: 'Small', desc: '87.5% — compact view' }, { value: 'medium', label: 'Medium', desc: '100% — default size' }, { value: 'large', label: 'Large', desc: '125% — increased readability' }, { value: 'extra-large', label: 'Extra large', desc: '150% — maximum readability' }] as option (option.value)}
				<label class="radio-option" class:selected={fontScaleStore.scale === option.value}>
					<input
						type="radio"
						name="fontScale"
						value={option.value}
						checked={fontScaleStore.scale === option.value}
						onchange={() => handleFontScaleChange(option.value as FontScale)}
					/>
					<span class="radio-indicator"></span>
					<span class="radio-content">
						<span class="radio-label">{option.label}</span>
						<span class="radio-desc">{option.desc}</span>
					</span>
				</label>
			{/each}
		</div>
		<p class="note-text">
			Font size changes take effect immediately and affect the entire application interface.
		</p>
	</fieldset>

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
		padding: 0;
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
