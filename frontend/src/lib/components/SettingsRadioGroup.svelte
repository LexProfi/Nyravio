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
		grid-template-columns: repeat(3, minmax(0, 1fr));
		gap: var(--space-2) var(--space-4);
		align-items: start;
	}
	.radio-group:where(:has(.radio-option:nth-child(even):last-child)) {
		grid-template-columns: repeat(2, minmax(0, 1fr));
	}
	@container (max-width:32rem) {
		.radio-group:not(:has(.radio-desc)) {
			display: flex;
			flex-wrap: wrap;
			gap: 0 var(--space-4);
		}
		.radio-group:has(.radio-desc):has(.radio-option:nth-child(odd):last-child) {
			grid-template-columns: minmax(0, 1fr);
		}
	}
	@container (max-width:21rem) {
		.radio-group:has(.radio-desc) {
			grid-template-columns: minmax(0, 1fr);
		}
	}
	.radio-option {
		display: flex;
		align-items: center;
		gap: var(--space-2);
		min-width: 0;
		min-height: var(--space-9);
		cursor: pointer;
		border-radius: var(--radius-sm);
	}
	.radio-option:has(.radio-desc) {
		align-items: flex-start;
	}
	.radio-option:hover .radio-label,
	.radio-option:has(.radio-indicator:checked) .radio-label {
		color: var(--color-accent-emphasis);
	}
	.radio-option:has(.radio-desc) .radio-indicator {
		margin-top: var(--space-1);
	}
	.radio-indicator {
		appearance: none;
		-webkit-appearance: none;
		flex: 0 0 0.875rem;
		width: 0.875rem;
		height: 0.875rem;
		margin: 0;
		padding: 0;
		border: 1px solid var(--color-border-strong);
		border-radius: var(--radius-full);
		background: var(--color-surface-elevated);
		cursor: pointer;
	}

	.radio-indicator:checked {
		border: 2px solid var(--color-accent-emphasis);
		background: var(--color-accent-emphasis);
		box-shadow: inset 0 0 0 2px var(--color-surface-elevated);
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

	@media (pointer: coarse) {
		.radio-option {
			min-height: var(--space-11);
		}
	}
	@media (forced-colors: active) {
		.radio-indicator {
			appearance: auto;
		}
	}
</style>
