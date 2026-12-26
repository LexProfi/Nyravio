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
	import { chatStore } from '#lib/chat/store.svelte.ts';
	import type { ThreadSummary } from '#lib/chat/types.ts';
	import { toast } from 'svelte-sonner';
	import Button from './Button.svelte';
	import Spinner from './Spinner.svelte';

	const transitionDuration = $derived(reducedMotionStore.active ? 0 : 150);

	let {
		thread,
		open,
		onclose
	}: {
		thread: ThreadSummary | null;
		open: boolean;
		onclose: () => void;
	} = $props();

	let dialogRef: HTMLDivElement | undefined = $state(undefined);
	let previouslyFocused: Element | null = $state(null);
	const pending = $derived(thread ? chatStore.shareOperation(thread.id) : undefined);
	const isCreatingLink = $derived(pending === 'create');
	const isRevoking = $derived(pending === 'revoke');
	let copied = $state(false);
	let revoked = $state(false);
	let copyTimeout: ReturnType<typeof setTimeout> | null = null;

	const shareId = $derived(thread?.shareId ?? null);
	const shareUrl = $derived(
		shareId
			? `${typeof window !== 'undefined' ? window.location.origin : ''}/shared/${shareId}`
			: ''
	);

	$effect(() => {
		if (open) {
			previouslyFocused = document.activeElement;
			copied = false;
			revoked = false;
			requestAnimationFrame(() => {
				const btn = dialogRef?.querySelector<HTMLButtonElement>('button');
				btn?.focus();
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
				onclose();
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

	async function createShareLink() {
		if (!thread || shareId || pending) return;
		try {
			await chatStore.shareThread(thread.id);
		} catch {
			toast.error('Failed to create share link');
		}
	}

	async function copyLink() {
		if (!shareUrl) return;
		try {
			await navigator.clipboard.writeText(shareUrl);
		} catch {
			toast.error('Failed to copy link');
			return;
		}
		copied = true;
		if (copyTimeout) clearTimeout(copyTimeout);
		copyTimeout = setTimeout(() => {
			copied = false;
		}, 2000);
	}

	async function revokeLink() {
		if (!thread || !shareId || pending) return;
		const id = thread.id;
		try {
			await chatStore.revokeShare(id);
			if (thread?.id === id) revoked = true;
		} catch {
			toast.error('Failed to revoke share link');
		}
	}

	function handleBackdropClick() {
		onclose();
	}
</script>

{#if open}
	<div
		class="share-backdrop"
		onclick={handleBackdropClick}
		role="presentation"
		transition:fade={{ duration: transitionDuration }}
	></div>
	<div
		class="share-dialog"
		role="dialog"
		aria-modal="true"
		aria-labelledby="share-dialog-title"
		bind:this={dialogRef}
		transition:fly={{ y: 8, duration: transitionDuration }}
	>
		<h2 id="share-dialog-title" class="share-title">Share conversation</h2>

		{#if isCreatingLink}
			<div class="share-loading">
				<Spinner size="sm" />
				<span>Creating share link…</span>
			</div>
		{:else if revoked}
			<p class="share-revoked">Link revoked. This conversation is no longer shared.</p>
		{:else if shareUrl}
			<div class="share-url-row">
				<input
					type="text"
					class="share-url-input"
					value={shareUrl}
					readonly
					aria-label="Share URL"
					onclick={(e) => (e.currentTarget as HTMLInputElement).select()}
				/>
				<Button variant="primary" size="sm" onclick={copyLink}>
					{copied ? 'Copied!' : 'Copy'}
				</Button>
			</div>
			<button type="button" class="revoke-link" onclick={revokeLink} disabled={isRevoking}>
				{isRevoking ? 'Revoking…' : 'Revoke link'}
			</button>
		{:else}
			<p class="share-hint">Anyone with the link will be able to read this conversation.</p>
			<Button variant="primary" onclick={createShareLink} loading={isCreatingLink}>
				Create share link
			</Button>
		{/if}

		<div class="share-actions">
			<Button variant="secondary" size="sm" onclick={onclose}>Done</Button>
		</div>
	</div>
{/if}

<style>
	.share-backdrop {
		position: fixed;
		inset: 0;
		background-color: var(--color-overlay);
		z-index: var(--z-modal);
		backdrop-filter: blur(var(--blur-sm));
	}

	.share-dialog {
		position: fixed;
		top: 50%;
		left: 50%;
		transform: translate(-50%, -50%);
		width: calc(100% - var(--space-8));
		max-width: 440px;
		background: var(--color-surface-elevated);
		border-radius: var(--radius-lg);
		box-shadow: var(--shadow-lg);
		padding: var(--space-5);
		z-index: calc(var(--z-modal) + 1);
		display: flex;
		flex-direction: column;
		gap: var(--space-3);
	}

	.share-title {
		font-size: var(--font-size-base);
		font-weight: var(--font-weight-semibold);
		color: var(--color-text-primary);
		margin: 0;
	}

	.share-loading {
		display: flex;
		align-items: center;
		gap: var(--space-2);
		font-size: var(--font-size-sm);
		color: var(--color-text-secondary);
		padding: var(--space-2) 0;
	}

	.share-revoked {
		font-size: var(--font-size-sm);
		color: var(--color-text-secondary);
		margin: 0;
	}

	.share-hint {
		font-size: var(--font-size-sm);
		color: var(--color-text-secondary);
		margin: 0;
	}

	.share-url-row {
		display: flex;
		gap: var(--space-2);
		align-items: center;
	}

	.share-url-input {
		flex: 1;
		padding: var(--space-1_5) var(--space-3);
		border: 1px solid var(--color-border-subtle);
		border-radius: var(--radius-md);
		background: var(--color-surface-sunken);
		color: var(--color-text-primary);
		font-family: var(--font-mono);
		font-size: var(--font-size-sm);
		cursor: text;
	}

	.share-url-input:focus {
		outline: none;
		border-color: var(--color-border-focus);
		box-shadow: 0 0 0 1px var(--color-border-focus);
	}

	.revoke-link {
		display: inline;
		padding: 0;
		border: none;
		background: none;
		font-family: var(--font-sans);
		font-size: var(--font-size-sm);
		color: var(--color-interactive-destructive);
		cursor: pointer;
		text-align: left;
	}

	.revoke-link:hover {
		text-decoration: underline;
	}

	.revoke-link:disabled {
		opacity: 0.5;
		cursor: not-allowed;
	}

	.revoke-link:focus-visible {
		outline: 2px solid var(--color-border-focus);
		outline-offset: 2px;
	}

	.share-actions {
		display: flex;
		justify-content: flex-end;
		margin-top: var(--space-1);
	}

	@media (prefers-reduced-motion: reduce) {
		.share-backdrop,
		.share-dialog {
			transition: none;
		}
	}
</style>
