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
	import { page } from '$app/state';
	import { goto } from '$app/navigation';

	function goHome() {
		goto('/');
	}

	function goBack() {
		if (window.history.length > 1) {
			window.history.back();
		} else {
			goto('/');
		}
	}
</script>

<div class="error-page">
	<div class="error-card">
		<div class="error-code">{page.status}</div>
		<h1 class="error-title">
			{#if page.status === 404}
				Page not found
			{:else if page.status === 500}
				Something went wrong
			{:else}
				An error occurred
			{/if}
		</h1>
		<p class="error-message">
			{#if page.error?.message}
				{page.error.message}
			{:else if page.status === 404}
				The page you're looking for doesn't exist or has been moved.
			{:else}
				An unexpected error occurred. Please try again.
			{/if}
		</p>
		<div class="error-actions">
			<button type="button" class="error-btn error-btn-primary" onclick={goHome}>
				<svg
					width="16"
					height="16"
					viewBox="0 0 24 24"
					fill="none"
					stroke="currentColor"
					stroke-width="2"
					stroke-linecap="round"
					stroke-linejoin="round"
					aria-hidden="true"
				>
					<path d="m3 9 9-7 9 7v11a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2z" />
					<polyline points="9 22 9 12 15 12 15 22" />
				</svg>
				Go home
			</button>
			<button type="button" class="error-btn error-btn-secondary" onclick={goBack}>
				<svg
					width="16"
					height="16"
					viewBox="0 0 24 24"
					fill="none"
					stroke="currentColor"
					stroke-width="2"
					stroke-linecap="round"
					stroke-linejoin="round"
					aria-hidden="true"
				>
					<path d="m15 18-6-6 6-6" />
				</svg>
				Go back
			</button>
		</div>
	</div>
</div>

<style>
	.error-page {
		display: flex;
		align-items: center;
		justify-content: center;
		min-height: 100vh;
		padding: var(--space-4);
		background-color: var(--color-bg);
	}

	.error-card {
		text-align: center;
		max-width: 420px;
	}

	.error-code {
		font-size: var(--font-size-4xl);
		font-weight: var(--font-weight-bold);
		color: var(--color-text-disabled);
		letter-spacing: -0.04em;
		line-height: 1;
	}

	.error-title {
		font-size: var(--font-size-xl);
		font-weight: var(--font-weight-semibold);
		color: var(--color-text-primary);
		margin: var(--space-3) 0 0;
	}

	.error-message {
		font-size: var(--font-size-sm);
		color: var(--color-text-secondary);
		margin: var(--space-2) 0 0;
		line-height: var(--line-height-relaxed);
	}

	.error-actions {
		display: flex;
		justify-content: center;
		gap: var(--space-3);
		margin-top: var(--space-6);
	}

	.error-btn {
		display: inline-flex;
		align-items: center;
		gap: var(--space-2);
		padding: var(--space-2_5) var(--space-5);
		border-radius: var(--radius-md);
		font-family: var(--font-sans);
		font-size: var(--font-size-sm);
		font-weight: var(--font-weight-medium);
		cursor: pointer;
		border: none;
		transition:
			background-color var(--duration-fast) var(--ease-out),
			color var(--duration-fast) var(--ease-out);
	}

	.error-btn:focus-visible {
		outline: 2px solid var(--color-border-focus);
		outline-offset: 2px;
	}

	.error-btn-primary {
		background-color: var(--color-accent-base);
		color: var(--color-accent-text);
	}

	.error-btn-primary:hover {
		background-color: var(--color-accent-hover);
	}

	.error-btn-secondary {
		background-color: var(--color-surface);
		color: var(--color-text-secondary);
		border: 1px solid var(--color-border-default);
	}

	.error-btn-secondary:hover {
		background-color: var(--color-state-hover-bg);
		color: var(--color-text-primary);
	}

	@media (prefers-reduced-motion: reduce) {
		.error-btn {
			transition: none;
		}
	}
</style>
