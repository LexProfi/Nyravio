<!--
 * Nyravio — Open-Source AI Workspace
 *
 * Copyright (c) 2026 Aleksandr Listopad.
 * Developed by EvaCortex Lab.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * SPDX-License-Identifier: Apache-2.0
 -->
<script lang="ts">
	interface RadioOption {
		value: string;
		label: string;
		desc?: string;
	}

	let {
		name,
		label,
		value,
		options,
		onchange
	}: {
		name: string;
		label: string;
		value: string;
		options: RadioOption[];
		onchange: (value: string) => void;
	} = $props();
</script>

<div class="radio-group" role="radiogroup" aria-label={label}>
	{#each options as option (option.value)}
		<label class="radio-option">
			<input
				class="radio-indicator"
				type="radio"
				{name}
				value={option.value}
				checked={value === option.value}
				onchange={() => onchange(option.value)}
			/>
			<span class="radio-content">
				<span class="radio-label">{option.label}</span>
				{#if option.desc}
					<span class="radio-desc">{option.desc}</span>
				{/if}
			</span>
		</label>
	{/each}
</div>

<style>
	.radio-group {
		display: grid;
		grid-template-columns: repeat(auto-fit, minmax(min(100%, 11rem), 1fr));
		gap: var(--space-1_5);
		min-width: 0;
	}

	.radio-group:has(.radio-option:nth-child(4):last-child) {
		grid-template-columns: repeat(auto-fit, minmax(min(100%, max(12rem, 45%)), 1fr));
	}
	.radio-option {
		display: flex;
		align-items: flex-start;
		gap: var(--space-2);
		min-width: 0;
		min-height: var(--space-11);
		padding: var(--space-2) var(--space-3);
		border: 1px solid var(--color-border-subtle);
		border-radius: var(--radius-md);
		background: transparent;
		cursor: pointer;
		transition:
			border-color var(--duration-fast) var(--ease-out),
			background-color var(--duration-fast) var(--ease-out);
	}

	.radio-option:hover {
		border-color: var(--color-border-default);
		background: var(--color-state-hover-bg);
	}

	.radio-option:has(.radio-indicator:checked) {
		border-color: var(--color-accent-subtle-border);
		background: var(--color-accent-subtle-bg);
	}

	/* The actual native radio is visible and remains in normal flow.
	   No off-screen focus target or duplicate visual selection state. */
	.radio-indicator {
		appearance: none;
		-webkit-appearance: none;
		flex: 0 0 var(--space-4);
		width: var(--space-4);
		height: var(--space-4);
		margin: var(--space-0_5) 0 0;
		padding: 0;
		border: 2px solid var(--color-border-strong);
		border-radius: var(--radius-full);
		background: var(--color-surface-elevated);
		cursor: pointer;
	}

	.radio-indicator:checked {
		border-color: var(--color-accent-emphasis);
		background: var(--color-accent-emphasis);
		box-shadow: inset 0 0 0 3px var(--color-surface-elevated);
	}

	.radio-option:has(.radio-indicator:focus-visible) {
		outline: 2px solid var(--color-border-focus);
		outline-offset: 2px;
	}

	.radio-content {
		display: flex;
		flex-direction: column;
		gap: var(--space-0_5);
		min-width: 0;
	}

	.radio-label {
		font-size: var(--font-size-sm);
		font-weight: var(--font-weight-medium);
		color: var(--color-text-primary);
	}

	.radio-desc {
		font-size: var(--font-size-xs);
		color: var(--color-text-secondary);
		line-height: var(--line-height-normal);
	}

	@media (prefers-reduced-motion: reduce) {
		.radio-option {
			transition: none;
		}
	}
</style>
