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

	const transitionDuration = $derived(reducedMotionStore.active ? 0 : 150);

	let {
		open,
		title,
		message,
		busy = false,
		confirmLabel = 'Confirm',
		variant = 'destructive',
		alternative,
		onconfirm,
		oncancel
	}: {
		open: boolean;
		title: string;
		message: string;
		busy?: boolean;
		confirmLabel?: string;
		variant?: 'destructive' | 'primary';
		alternative?: { label: string; action: () => void };
		onconfirm: () => void;
		oncancel: () => void;
	} = $props();

	let dialogRef: HTMLDivElement | undefined = $state(undefined);
	let previouslyFocused: Element | null = $state(null);

	$effect(() => {
		if (open) {
			previouslyFocused = document.activeElement;
			requestAnimationFrame(() => {
				const cancelBtn = dialogRef?.querySelector<HTMLButtonElement>('.confirm-actions button');
				cancelBtn?.focus();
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
					'button, [href], input, select, textarea, [tabindex]:not([tabindex="-1"])'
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

	function handleBackdropClick() {
		oncancel();
	}
</script>

{#if open}
	<div
		class="confirm-backdrop"
		onclick={handleBackdropClick}
		role="presentation"
		transition:fade={{ duration: transitionDuration }}
	></div>
	<div
		class="confirm-dialog"
		role="alertdialog"
		aria-modal="true"
		aria-labelledby="confirm-dialog-title"
		bind:this={dialogRef}
		transition:fly={{ y: 8, duration: transitionDuration }}
	>
		<h2 id="confirm-dialog-title" class="confirm-title">{title}</h2>
		<p class="confirm-message">{message}</p>
		<div class="confirm-actions">
			<Button variant="secondary" size="sm" disabled={busy} onclick={oncancel}>Cancel</Button>
			{#if alternative}
				<Button variant="primary" size="sm" disabled={busy} onclick={alternative.action}
					>{alternative.label}</Button
				>
			{/if}
			<Button {variant} size="sm" disabled={busy} onclick={onconfirm}>{confirmLabel}</Button>
		</div>
	</div>
{/if}

<style>
	.confirm-backdrop {
		position: fixed;
		inset: 0;
		background-color: var(--color-overlay);
		z-index: var(--z-modal);
		backdrop-filter: blur(var(--blur-sm));
	}

	.confirm-dialog {
		position: fixed;
		top: 50%;
		left: 50%;
		transform: translate(-50%, -50%);
		width: calc(100% - var(--space-8));
		max-width: 400px;
		background: var(--color-surface-elevated);
		border-radius: var(--radius-lg);
		box-shadow: var(--shadow-lg);
		padding: var(--space-5);
		z-index: calc(var(--z-modal) + 1);
		display: flex;
		flex-direction: column;
		gap: var(--space-3);
	}

	.confirm-title {
		font-size: var(--font-size-base);
		font-weight: var(--font-weight-semibold);
		color: var(--color-text-primary);
		margin: 0;
	}

	.confirm-message {
		white-space: pre-line;
		overflow-wrap: anywhere;
		max-height: 45vh;
		overflow-y: auto;
		font-size: var(--font-size-sm);
		color: var(--color-text-secondary);
		line-height: var(--leading-relaxed);
		margin: 0;
	}

	.confirm-actions {
		display: flex;
		flex-wrap: wrap;
		justify-content: flex-end;
		gap: var(--space-2);
		margin-top: var(--space-1);
	}

	@media (prefers-reduced-motion: reduce) {
		.confirm-backdrop,
		.confirm-dialog {
			transition: none;
		}
	}
</style>
