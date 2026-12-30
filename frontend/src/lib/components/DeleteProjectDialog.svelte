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

	const transitionDuration = $derived(reducedMotionStore.active ? 0 : 150);

	let {
		open,
		projectName,
		onconfirm,
		oncancel
	}: {
		open: boolean;
		projectName: string;
		onconfirm: () => void;
		oncancel: () => void;
	} = $props();

	let confirmInput = $state('');
	let dialogRef: HTMLDivElement | undefined = $state(undefined);
	let previouslyFocused: Element | null = $state(null);

	const canDelete = $derived(confirmInput.trim() === projectName);

	$effect(() => {
		if (open) {
			previouslyFocused = document.activeElement;
			confirmInput = '';
			requestAnimationFrame(() => {
				dialogRef?.querySelector<HTMLInputElement>('input')?.focus();
			});
		} else if (previouslyFocused) {
			(previouslyFocused as HTMLElement).focus?.();
			previouslyFocused = null;
		}
	});

	$effect(() => {
		if (!open) return;
		function handleKeydown(e: KeyboardEvent) {
			if (e.key === 'Escape') {
				oncancel();
				return;
			}
			if (e.key === 'Tab' && dialogRef) {
				const focusable = dialogRef.querySelectorAll<HTMLElement>(
					'button:not(:disabled), input, [tabindex]:not([tabindex="-1"])'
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
</script>

{#if open}
	<div
		class="dialog-backdrop"
		onclick={oncancel}
		role="presentation"
		transition:fade={{ duration: transitionDuration }}
	></div>
	<div
		class="dialog"
		role="alertdialog"
		aria-modal="true"
		aria-labelledby="delete-project-title"
		bind:this={dialogRef}
		transition:fly={{ y: 8, duration: transitionDuration }}
	>
		<h2 id="delete-project-title" class="dialog-title">Delete project</h2>
		<p class="dialog-warning">
			This will permanently delete <strong>{projectName}</strong> and withdraw access to its conversations,
			publications and project sources. Personal collections remain with their owners. This action cannot
			be undone.
		</p>
		<p class="dialog-instruction">
			Type <strong>{projectName}</strong> to confirm.
		</p>

		<Input placeholder={projectName} bind:value={confirmInput} autocomplete="off" />

		<div class="dialog-actions">
			<Button variant="secondary" size="sm" onclick={oncancel}>Cancel</Button>
			<Button variant="destructive" size="sm" onclick={onconfirm} disabled={!canDelete}>
				Delete project
			</Button>
		</div>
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
		max-width: 440px;
		background: var(--color-surface-elevated);
		border-radius: var(--radius-lg);
		box-shadow: var(--shadow-lg);
		padding: var(--space-6);
		z-index: calc(var(--z-modal) + 1);
		display: flex;
		flex-direction: column;
		gap: var(--space-3);
	}

	.dialog-title {
		font-size: var(--font-size-lg);
		font-weight: var(--font-weight-semibold);
		color: var(--color-interactive-destructive);
		margin: 0;
	}

	.dialog-warning {
		font-size: var(--font-size-sm);
		color: var(--color-text-secondary);
		line-height: var(--leading-relaxed);
		margin: 0;
	}

	.dialog-instruction {
		font-size: var(--font-size-sm);
		color: var(--color-text-tertiary);
		margin: 0;
	}

	.dialog-actions {
		display: flex;
		justify-content: flex-end;
		gap: var(--space-2);
		margin-top: var(--space-2);
	}
</style>
