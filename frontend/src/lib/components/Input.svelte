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
	import type { HTMLInputAttributes } from 'svelte/elements';

	interface Props extends HTMLInputAttributes {
		label?: string;
		error?: string;
		value?: string;
	}

	let {
		label,
		error,
		type = 'text',
		id,
		disabled,
		value = $bindable(''),
		...rest
	}: Props = $props();

	let showPassword = $state(false);
	const inputId = $derived(id ?? label?.toLowerCase().replace(/\s+/g, '-'));
	const isPassword = $derived(type === 'password');
	const inputType = $derived(isPassword && showPassword ? 'text' : type);
</script>

<div class="input-group">
	{#if label}
		<label for={inputId} class="input-label">
			{label}
		</label>
	{/if}

	<div class="input-wrapper" class:input-error={!!error} class:input-disabled={disabled}>
		<input
			{...rest}
			id={inputId}
			type={inputType}
			{disabled}
			class="input-field"
			bind:value
			aria-invalid={!!error}
			aria-describedby={error ? `${inputId}-error` : undefined}
		/>

		{#if isPassword}
			<button
				type="button"
				class="password-toggle"
				onclick={() => (showPassword = !showPassword)}
				aria-label={showPassword ? 'Hide password' : 'Show password'}
			>
				{#if showPassword}
					<svg
						width="18"
						height="18"
						viewBox="0 0 24 24"
						fill="none"
						stroke="currentColor"
						stroke-width="2"
						stroke-linecap="round"
						stroke-linejoin="round"
						aria-hidden="true"
					>
						<path
							d="M17.94 17.94A10.07 10.07 0 0 1 12 20c-7 0-11-8-11-8a18.45 18.45 0 0 1 5.06-5.94"
						/>
						<path d="M9.9 4.24A9.12 9.12 0 0 1 12 4c7 0 11 8 11 8a18.5 18.5 0 0 1-2.16 3.19" />
						<line x1="1" y1="1" x2="23" y2="23" />
					</svg>
				{:else}
					<svg
						width="18"
						height="18"
						viewBox="0 0 24 24"
						fill="none"
						stroke="currentColor"
						stroke-width="2"
						stroke-linecap="round"
						stroke-linejoin="round"
						aria-hidden="true"
					>
						<path d="M1 12s4-8 11-8 11 8 11 8-4 8-11 8-11-8-11-8z" />
						<circle cx="12" cy="12" r="3" />
					</svg>
				{/if}
			</button>
		{/if}
	</div>

	{#if error}
		<p id="{inputId}-error" class="input-error-text" role="alert">
			{error}
		</p>
	{/if}
</div>

<style>
	.input-group {
		display: flex;
		flex-direction: column;
		gap: var(--space-1);
	}

	.input-label {
		font-size: var(--font-size-sm);
		font-weight: var(--font-weight-medium);
		color: var(--color-text-secondary);
	}

	.input-wrapper {
		display: flex;
		align-items: center;
		border: 1px solid var(--color-border-default);
		border-radius: var(--radius-md);
		background-color: var(--color-surface);
		transition:
			border-color var(--duration-fast) var(--ease-out),
			box-shadow var(--duration-fast) var(--ease-out);
	}

	.input-wrapper:focus-within {
		border-color: var(--color-border-focus);
		box-shadow: 0 0 0 1px var(--color-border-focus);
	}

	.input-error {
		border-color: var(--color-feedback-error-border);
	}
	.input-error:focus-within {
		border-color: var(--color-feedback-error-border);
		box-shadow: 0 0 0 1px var(--color-feedback-error-border);
	}

	.input-disabled {
		opacity: 0.5;
		pointer-events: none;
	}

	.input-field {
		flex: 1;
		min-width: 0;
		height: var(--space-10);
		padding: 0 var(--space-3);
		background: transparent;
		border: none;
		outline: none;
		font-size: var(--font-size-sm);
		color: var(--color-text-primary);
		width: 100%;
	}

	.input-field::placeholder {
		color: var(--color-text-tertiary);
	}

	.password-toggle {
		display: flex;
		align-items: center;
		justify-content: center;
		width: var(--space-10);
		height: var(--space-10);
		background: none;
		border: none;
		border-radius: var(--radius-sm);
		color: var(--color-text-tertiary);
		cursor: pointer;
		flex-shrink: 0;
		transition: color var(--duration-fast) var(--ease-out);
	}
	.password-toggle:hover {
		color: var(--color-text-secondary);
	}
	.password-toggle:focus-visible {
		outline: 2px solid var(--color-border-focus);
		outline-offset: -2px;
	}

	.input-error-text {
		font-size: var(--font-size-xs);
		color: var(--color-feedback-error-fg);
		margin: 0;
	}
</style>
