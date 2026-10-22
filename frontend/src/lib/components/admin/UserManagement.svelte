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
	import { toast } from 'svelte-sonner';
	import { adminApi } from '#lib/admin/api.ts';
	import type { AdminCustomInstructionsResponse } from '#lib/admin/types.ts';
	import Button from '../Button.svelte';

	let userId = $state('');
	let unlocking = $state(false);

	let instructionsUserId = $state('');
	let instructionsLoading = $state(false);
	let instructionsResult = $state<AdminCustomInstructionsResponse | null>(null);

	async function handleUnlock() {
		const trimmed = userId.trim();
		if (!trimmed || unlocking) return;
		unlocking = true;
		try {
			await adminApi.unlockUser(trimmed);
			toast.success(`User ${trimmed} has been unlocked`);
			userId = '';
		} catch (err) {
			toast.error(err instanceof Error ? err.message : 'Failed to unlock user');
		} finally {
			unlocking = false;
		}
	}

	async function handleViewInstructions() {
		const trimmed = instructionsUserId.trim();
		if (!trimmed || instructionsLoading) return;
		instructionsLoading = true;
		instructionsResult = null;
		try {
			instructionsResult = await adminApi.getUserCustomInstructions(trimmed);
		} catch (err) {
			toast.error(err instanceof Error ? err.message : 'Failed to load instructions');
		} finally {
			instructionsLoading = false;
		}
	}
</script>

<div class="user-section">
	<div class="subsection">
		<h4 class="subsection-title">Unlock user account</h4>
		<p class="subsection-desc">
			Unlock a user account that has been locked due to failed login attempts.
		</p>
		<form
			onsubmit={(e) => {
				e.preventDefault();
				handleUnlock();
			}}
			class="inline-form"
			novalidate
		>
			<input
				type="text"
				class="user-input"
				bind:value={userId}
				placeholder="User ID"
				aria-label="User ID to unlock"
			/>
			<Button
				variant="primary"
				size="sm"
				type="submit"
				disabled={userId.trim().length === 0}
				loading={unlocking}
			>
				Unlock
			</Button>
		</form>
	</div>

	<div class="subsection">
		<h4 class="subsection-title">View user instructions</h4>
		<p class="subsection-desc">View custom AI instructions set by a specific user.</p>
		<form
			onsubmit={(e) => {
				e.preventDefault();
				handleViewInstructions();
			}}
			class="inline-form"
			novalidate
		>
			<input
				type="text"
				class="user-input"
				bind:value={instructionsUserId}
				placeholder="User ID"
				aria-label="User ID to view instructions"
			/>
			<Button
				variant="secondary"
				size="sm"
				type="submit"
				disabled={instructionsUserId.trim().length === 0}
				loading={instructionsLoading}
			>
				View
			</Button>
		</form>
		{#if instructionsResult}
			<div class="instructions-result">
				<span class="instructions-label">Instructions for {instructionsResult.userId}:</span>
				{#if instructionsResult.customInstructions}
					<pre class="instructions-text">{instructionsResult.customInstructions}</pre>
				{:else}
					<p class="instructions-empty">No custom instructions set.</p>
				{/if}
			</div>
		{/if}
	</div>
</div>

<style>
	.user-section {
		display: flex;
		flex-direction: column;
		gap: var(--space-6);
	}

	.subsection {
		display: flex;
		flex-direction: column;
		gap: var(--space-2);
	}

	.subsection-title {
		font-size: var(--font-size-sm);
		font-weight: var(--font-weight-medium);
		color: var(--color-text-primary);
		margin: 0;
	}

	.subsection-desc {
		font-size: var(--font-size-xs);
		color: var(--color-text-tertiary);
		margin: 0;
		line-height: var(--leading-relaxed);
	}

	.inline-form {
		display: flex;
		align-items: center;
		gap: var(--space-2);
		margin-top: var(--space-1);
	}

	.user-input {
		flex: 1;
		max-width: 300px;
		padding: var(--space-2) var(--space-3);
		border: 1px solid var(--color-border-default);
		border-radius: var(--radius-md);
		background: var(--color-surface-elevated);
		color: var(--color-text-primary);
		font-family: var(--font-sans);
		font-size: var(--font-size-sm);
	}

	.user-input::placeholder {
		color: var(--color-text-disabled);
	}

	.user-input:focus {
		outline: none;
		border-color: var(--color-border-focus);
		box-shadow: 0 0 0 1px var(--color-border-focus);
	}

	.instructions-result {
		margin-top: var(--space-2);
		border: 1px solid var(--color-border-subtle);
		border-radius: var(--radius-md);
		padding: var(--space-3);
	}

	.instructions-label {
		font-size: var(--font-size-xs);
		font-weight: var(--font-weight-medium);
		color: var(--color-text-secondary);
	}

	.instructions-text {
		margin: var(--space-2) 0 0;
		font-family: var(--font-sans);
		font-size: var(--font-size-sm);
		color: var(--color-text-primary);
		white-space: pre-wrap;
		word-break: break-word;
		line-height: var(--leading-relaxed);
	}

	.instructions-empty {
		margin: var(--space-2) 0 0;
		font-size: var(--font-size-sm);
		color: var(--color-text-tertiary);
		font-style: italic;
	}
</style>
