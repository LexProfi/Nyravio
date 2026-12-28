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
	import { fade, fly } from 'svelte/transition';
	import { reducedMotionStore } from '#lib/stores/reducedMotion.svelte.ts';
	import Button from './Button.svelte';
	import Input from './Input.svelte';
	import UserPicker from './admin/UserPicker.svelte';

	const transitionDuration = $derived(reducedMotionStore.active ? 0 : 150);

	let {
		open,
		directory = false,
		isLoading = false,
		onclose,
		onadd
	}: {
		open: boolean;
		directory?: boolean;
		isLoading?: boolean;
		onclose: () => void;
		onadd: (userId: string) => void;
	} = $props();

	let userId = $state('');
	let error = $state('');
	let dialogRef: HTMLDivElement | undefined = $state(undefined);

	$effect(() => {
		if (open) {
			userId = '';
			error = '';
			requestAnimationFrame(() => {
				dialogRef?.querySelector<HTMLInputElement>('input')?.focus();
			});
		}
	});

	$effect(() => {
		if (!open) return;
		function handleKeydown(e: KeyboardEvent) {
			if (e.key === 'Escape') {
				onclose();
				return;
			}
			if (e.key === 'Tab' && dialogRef) {
				const focusable = dialogRef.querySelectorAll<HTMLElement>(
					'button, input, [tabindex]:not([tabindex="-1"])'
				);
				if (focusable.length === 0) return;
				const first = focusable[0];
				const last = focusable[focusable.length - 1];
				if (e.shiftKey && document.activeElement === first) {
					e.preventDefault();
					last.focus();
				} else if (!e.shiftKey && document.activeElement === last) {
					e.preventDefault();
					first.focus();
				}
			}
		}
		document.addEventListener('keydown', handleKeydown);
		return () => document.removeEventListener('keydown', handleKeydown);
	});

	function handleSubmit() {
		const trimmed = userId.trim();
		if (!trimmed) {
			error = 'User ID is required';
			return;
		}
		error = '';
		onadd(trimmed);
	}
</script>

{#if open}
	<div
		class="dialog-backdrop"
		onclick={onclose}
		role="presentation"
		transition:fade={{ duration: transitionDuration }}
	></div>
	<div
		class="dialog"
		role="dialog"
		aria-modal="true"
		aria-labelledby="add-member-title"
		bind:this={dialogRef}
		transition:fly={{ y: 8, duration: transitionDuration }}
	>
		<h2 id="add-member-title" class="dialog-title">Add member</h2>

		<form
			class="dialog-form"
			onsubmit={(e) => {
				e.preventDefault();
				handleSubmit();
			}}
		>
			{#if directory}<UserPicker onselect={(id) => (userId = id)} />{#if error}<span role="alert"
						>{error}</span
					>{/if}{:else}<Input
					label="User ID"
					placeholder="Enter user ID"
					bind:value={userId}
					{error}
					autocomplete="off"
				/>{/if}

			<div class="dialog-actions">
				<Button variant="secondary" size="sm" onclick={onclose}>Cancel</Button>
				<Button variant="primary" size="sm" onclick={handleSubmit} disabled={isLoading}>
					{isLoading ? 'Adding...' : 'Add'}
				</Button>
			</div>
		</form>
	</div>
{/if}

<style>
	.dialog-backdrop {
		position: fixed;
		inset: 0;
		background-color: var(--color-overlay);
		z-index: var(--z-modal);
		backdrop-filter: blur(var(--blur-sm));
	}

	.dialog {
		position: fixed;
		top: 50%;
		left: 50%;
		transform: translate(-50%, -50%);
		width: calc(100% - var(--space-8));
		max-width: 400px;
		background: var(--color-surface-elevated);
		border-radius: var(--radius-lg);
		box-shadow: var(--shadow-lg);
		padding: var(--space-6);
		z-index: calc(var(--z-modal) + 1);
		display: flex;
		flex-direction: column;
		gap: var(--space-4);
	}

	.dialog-title {
		font-size: var(--font-size-lg);
		font-weight: var(--font-weight-semibold);
		color: var(--color-text-primary);
		margin: 0;
	}

	.dialog-form {
		display: flex;
		flex-direction: column;
		gap: var(--space-4);
	}

	.dialog-actions {
		display: flex;
		justify-content: flex-end;
		gap: var(--space-2);
		margin-top: var(--space-1);
	}
</style>
