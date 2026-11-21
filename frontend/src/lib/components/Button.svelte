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
	import Spinner from './Spinner.svelte';
	import type { Snippet } from 'svelte';
	import type { HTMLButtonAttributes } from 'svelte/elements';

	interface Props extends HTMLButtonAttributes {
		variant?: 'primary' | 'secondary' | 'ghost' | 'destructive';
		size?: 'sm' | 'md' | 'lg';
		loading?: boolean;
		fullWidth?: boolean;
		children: Snippet;
	}

	let {
		variant = 'primary',
		size = 'md',
		loading = false,
		fullWidth = false,
		disabled,
		children,
		...rest
	}: Props = $props();

	const isDisabled = $derived(disabled || loading);
</script>

<button
	class="btn btn-{variant} btn-{size}"
	class:btn-full={fullWidth}
	disabled={isDisabled}
	{...rest}
>
	{#if loading}
		<span class="btn-spinner">
			<Spinner size="sm" />
		</span>
	{/if}
	<span class="btn-label" class:btn-label-hidden={loading}>
		{@render children()}
	</span>
</button>

<style>
	.btn {
		display: inline-flex;
		align-items: center;
		justify-content: center;
		gap: var(--space-2);
		border-radius: var(--radius-md);
		font-weight: var(--font-weight-medium);
		cursor: pointer;
		border: 1px solid transparent;
		transition:
			background-color var(--duration-fast) var(--ease-out),
			border-color var(--duration-fast) var(--ease-out),
			color var(--duration-fast) var(--ease-out);
		position: relative;
		white-space: nowrap;
		user-select: none;
	}

	.btn:focus-visible {
		outline: 2px solid var(--color-border-focus);
		outline-offset: 2px;
	}

	.btn:disabled {
		cursor: not-allowed;
		opacity: 0.5;
	}

	.btn-sm {
		height: 2.25rem;
		padding: 0 var(--space-3);
		font-size: var(--font-size-sm);
	}
	.btn-md {
		height: var(--space-10);
		padding: 0 var(--space-4);
		font-size: var(--font-size-sm);
	}
	.btn-lg {
		height: var(--space-11);
		padding: 0 var(--space-5);
		font-size: var(--font-size-base);
	}

	.btn-primary {
		background-color: var(--color-accent);
		color: var(--color-accent-text);
	}
	.btn-primary:hover:not(:disabled) {
		background-color: var(--color-accent-hover);
	}
	.btn-primary:active:not(:disabled) {
		background-color: var(--color-accent-active);
	}

	.btn-secondary {
		background-color: var(--color-surface);
		color: var(--color-text-primary);
		border-color: var(--color-border-default);
	}
	.btn-secondary:hover:not(:disabled) {
		background-color: var(--color-state-hover-bg);
	}
	.btn-secondary:active:not(:disabled) {
		background-color: var(--color-state-active-bg);
	}

	.btn-ghost {
		background-color: transparent;
		color: var(--color-text-secondary);
	}
	.btn-ghost:hover:not(:disabled) {
		background-color: var(--color-state-hover-bg);
		color: var(--color-text-primary);
	}
	.btn-ghost:active:not(:disabled) {
		background-color: var(--color-state-active-bg);
	}

	.btn-destructive {
		background-color: var(--color-interactive-destructive);
		color: var(--color-accent-text);
	}
	.btn-destructive:hover:not(:disabled) {
		background-color: var(--color-interactive-destructive-hover);
	}
	.btn-destructive:active:not(:disabled) {
		background-color: var(--color-interactive-destructive-active);
	}

	@media (pointer: coarse) {
		.btn {
			min-height: var(--space-11);
		}
	}

	.btn-full {
		width: 100%;
	}

	.btn-spinner {
		position: absolute;
		display: flex;
		align-items: center;
		justify-content: center;
	}

	.btn-label {
		display: flex;
		align-items: center;
		gap: var(--space-2);
	}

	.btn-label-hidden {
		visibility: hidden;
	}
</style>
