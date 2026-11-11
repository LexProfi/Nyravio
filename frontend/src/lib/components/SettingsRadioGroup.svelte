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
		<label class="radio-option" class:selected={value === option.value}>
			<input
				type="radio"
				{name}
				value={option.value}
				checked={value === option.value}
				onchange={() => onchange(option.value)}
			/>
			<span class="radio-indicator" aria-hidden="true"></span>
			<span class="radio-content">
				<span class="radio-label">{option.label}</span>
				{#if option.desc}<span class="radio-desc">{option.desc}</span>{/if}
			</span>
		</label>
	{/each}
</div>

<style>
	.radio-group {
		display: flex;
		flex-direction: column;
		gap: var(--space-1_5);
	}

	.radio-option {
		display: flex;
		align-items: flex-start;
		gap: var(--space-3);
		min-height: var(--space-11);
		padding: var(--space-2_5) var(--space-3);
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

	.radio-option.selected {
		border-color: var(--color-accent-subtle-border);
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
	}

	.radio-option.selected .radio-indicator {
		border-color: var(--color-accent-emphasis);
	}

	.radio-option.selected .radio-indicator::after {
		content: '';
		position: absolute;
		inset: 3px;
		border-radius: var(--radius-full);
		background: var(--color-accent-emphasis);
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
		.radio-option { transition: none; }
	}
</style>
