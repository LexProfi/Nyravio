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
	let {
		label,
		description,
		describedBy,
		checked,
		disabled = false,
		onchange
	}: {
		label: string;
		description?: string;
		describedBy?: string;
		checked: boolean;
		disabled?: boolean;
		onchange: (event: Event) => void;
	} = $props();
</script>

<label class="toggle-row">
	<span class="toggle-content">
		<span class="toggle-label">{label}</span>
		{#if description}<span class="toggle-desc">{description}</span>{/if}
	</span>
	<input
		type="checkbox"
		class="toggle-input"
		aria-describedby={describedBy}
		{checked}
		{disabled}
		{onchange}
	/>
</label>

<style>
	.toggle-row {
		display: flex;
		align-items: center;
		justify-content: space-between;
		min-height: var(--space-11);
		gap: var(--space-4);
		cursor: pointer;
	}
	.toggle-row:not(:first-child) {
		border-top: 1px solid var(--color-border-subtle);
		padding-top: var(--space-2);
	}
	.toggle-content {
		display: grid;
		gap: var(--space-0_5);
	}
	.toggle-label {
		font-size: var(--font-size-sm);
		font-weight: var(--font-weight-medium);
		color: var(--color-text-primary);
	}
	.toggle-desc {
		font-size: var(--font-size-xs);
		color: var(--color-text-secondary);
		line-height: var(--leading-relaxed);
	}
	.toggle-input {
		appearance: none;
		flex: none;
		width: 1.875rem;
		height: 1.125rem;
		margin: 0;
		padding: 0.125rem;
		border: none;
		border-radius: var(--radius-full);
		background: var(--color-border-strong);
		cursor: inherit;
	}
	.toggle-input::before {
		content: '';
		display: block;
		width: 0.875rem;
		height: 0.875rem;
		border-radius: inherit;
		background: white;
	}
	.toggle-input:checked {
		background: var(--color-accent-base);
	}
	.toggle-input:checked::before {
		transform: translateX(0.75rem);
	}
	.toggle-input:focus-visible {
		outline: 2px solid var(--color-border-focus);
		outline-offset: 3px;
	}
	.toggle-row:has(:disabled) {
		cursor: default;
		opacity: 0.65;
	}
	@media (prefers-reduced-motion: no-preference) {
		.toggle-input::before {
			transition: transform var(--duration-fast) var(--ease-out);
		}
	}
	@media (forced-colors: active) {
		.toggle-input {
			appearance: auto;
		}
		.toggle-input::before {
			display: none;
		}
	}
</style>
