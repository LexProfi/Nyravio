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
	import { themeStore } from '#lib/theme/store.svelte.ts';
	import Button from '#lib/components/Button.svelte';

	let { oncontinue }: { oncontinue: () => void } = $props();

	const themes = [
		{ id: 'light' as const, label: 'Light', description: 'Clean and bright' },
		{ id: 'dark' as const, label: 'Dark', description: 'Easy on the eyes' },
		{ id: 'system' as const, label: 'System', description: 'Follows your OS' }
	];

	function selectTheme(id: 'light' | 'dark' | 'system') {
		themeStore.setTheme(id);
	}
</script>

<div class="theme-step">
	<h2 id="onboarding-title" class="step-title">Choose your theme</h2>
	<p class="step-description">You can change this at any time from settings.</p>

	<div class="theme-grid" role="radiogroup" aria-label="Theme options">
		{#each themes as theme (theme.id)}
			<button
				class="theme-card"
				class:selected={themeStore.preference === theme.id}
				class:theme-light={theme.id === 'light'}
				class:theme-dark={theme.id === 'dark'}
				class:theme-system={theme.id === 'system'}
				role="radio"
				aria-checked={themeStore.preference === theme.id}
				onclick={() => selectTheme(theme.id)}
			>
				<div
					class="theme-preview"
					class:preview-light={theme.id === 'light' || theme.id === 'system'}
					class:preview-dark={theme.id === 'dark'}
				>
					<div class="preview-sidebar"></div>
					<div class="preview-content">
						<div class="preview-line short"></div>
						<div class="preview-line long"></div>
						<div class="preview-line medium"></div>
					</div>
				</div>
				<span class="theme-label">{theme.label}</span>
				<span class="theme-desc">{theme.description}</span>
			</button>
		{/each}
	</div>

	<div class="step-action">
		<Button variant="primary" size="md" onclick={oncontinue}>Continue</Button>
	</div>
</div>

<style>
	.theme-step {
		display: flex;
		flex-direction: column;
		gap: var(--space-4);
	}

	.step-title {
		font-size: var(--font-size-lg);
		font-weight: var(--font-weight-semibold);
		color: var(--color-text-primary);
		margin: 0;
	}

	.step-description {
		font-size: var(--font-size-sm);
		color: var(--color-text-tertiary);
		margin: 0;
	}

	.theme-grid {
		display: grid;
		grid-template-columns: repeat(3, 1fr);
		gap: var(--space-3);
	}

	@media (max-width: 480px) {
		.theme-grid {
			grid-template-columns: 1fr;
		}
		.theme-grid .theme-card {
			display: grid;
			grid-template-columns: 28% 1fr;
			text-align: left;
			gap: var(--space-1) var(--space-3);
		}
		.theme-preview {
			grid-row: span 2;
		}
	}

	.theme-card {
		display: flex;
		flex-direction: column;
		align-items: center;
		gap: var(--space-2);
		padding: var(--space-3);
		border: 2px solid var(--color-border-subtle);
		border-radius: var(--radius-lg);
		background: var(--color-surface);
		cursor: pointer;
		font-family: var(--font-sans);
		transition:
			border-color var(--duration-fast) var(--ease-out),
			transform var(--duration-fast) var(--ease-out);
	}

	.theme-card:hover {
		border-color: var(--color-border-default);
	}

	.theme-card.selected {
		border-color: var(--color-accent);
		transform: scale(1.02);
	}

	.theme-card:focus-visible {
		outline: 2px solid var(--color-border-focus);
		outline-offset: 2px;
	}

	.theme-preview {
		width: 100%;
		aspect-ratio: 16 / 10;
		border-radius: var(--radius-md);
		display: flex;
		overflow: hidden;
		border: 1px solid var(--color-border-subtle);
	}

	.preview-light {
		background: #f8f9fa;
	}

	.preview-dark {
		background: #1a1b1e;
	}

	.preview-sidebar {
		width: 30%;
		border-right: 1px solid rgba(128, 128, 128, 0.2);
	}

	.preview-light .preview-sidebar {
		background: #f0f1f3;
	}

	.preview-dark .preview-sidebar {
		background: #141517;
	}

	.preview-content {
		flex: 1;
		padding: 15%;
		display: flex;
		flex-direction: column;
		gap: 8%;
		justify-content: center;
	}

	.preview-line {
		height: 3px;
		border-radius: 2px;
	}

	.preview-light .preview-line {
		background: #d1d5db;
	}

	.preview-dark .preview-line {
		background: #374151;
	}

	.preview-line.short {
		width: 40%;
	}

	.preview-line.long {
		width: 80%;
	}

	.preview-line.medium {
		width: 60%;
	}

	.theme-label {
		font-size: var(--font-size-sm);
		font-weight: var(--font-weight-medium);
		color: var(--color-text-primary);
	}

	.theme-desc {
		font-size: var(--font-size-xs);
		color: var(--color-text-tertiary);
	}

	.step-action {
		display: flex;
		justify-content: center;
		margin-top: auto;
	}

	@media (prefers-reduced-motion: reduce) {
		.theme-card {
			transition: none;
		}
	}
</style>
