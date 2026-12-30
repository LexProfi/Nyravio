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
	import { untrack } from 'svelte';
	import { fade, fly } from 'svelte/transition';
	import { reducedMotionStore } from '#lib/stores/reducedMotion.svelte.ts';
	import { chatStore } from '#lib/chat/store.svelte.ts';
	import { api } from '#lib/api/client.ts';
	import type {
		Publication,
		ShareAction,
		ThreadSummary,
		SnapshotReview,
		SharedChatMessage
	} from '#lib/chat/types.ts';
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
	let publication = $state<Publication>();
	let review = $state<SnapshotReview & { operation: 'create' | 'update' }>();
	let notice = $state('');
	let busy = $state(false);
	let copied = $state(false);
	let revoked = $state(false);
	let failure = $state(false);
	let includeCanvas = $state(false);
	let hours = $state<number | undefined>();
	let now = $state(0);
	let generation = 0;
	const dialogThreadId = $derived(open ? thread?.id : null);
	let copyTimeout: ReturnType<typeof setTimeout> | undefined;
	const remaining = $derived(
		publication?.expiresAt
			? Math.max(0, Math.ceil((Date.parse(publication.expiresAt) - now) / 1000))
			: 0
	);
	const active = $derived(publication?.status === 'active' && remaining > 0);
	const valid = $derived(
		hours === undefined || (Number.isInteger(hours) && hours > 0 && hours <= 8760)
	);
	const shareUrl = $derived(
		active && publication?.shareId
			? window.location.origin +
					'/shared/view#' +
					publication.shareId +
					(publication.tenantHint ? '~' + encodeURIComponent(publication.tenantHint) : '')
			: ''
	);
	function apply(next: Publication) {
		review = undefined;
		publication = next;
		includeCanvas = next.snapshot?.includeCanvas ?? false;
		now = Date.parse(next.serverTime);
		hours = undefined;
		copied = false;
	}
	$effect(() => {
		const id = dialogThreadId;
		const ticket = ++generation;
		review = undefined;
		notice = '';
		publication = undefined;
		busy = false;
		failure = false;
		revoked = false;
		copied = false;
		if (!id) return;
		const controller = new AbortController();
		const load = async () => {
			try {
				const next = await api.get<Publication>(
					'/api/threads/' + id + '/share',
					false,
					controller.signal
				);
				if (ticket === generation) apply(next);
			} catch {
				if (ticket === generation) failure = true;
			}
		};
		// Refreshing credentials in a second tab must not discard an open comparison.
		untrack(load);
		return () => {
			generation++;
			controller.abort();
			clearTimeout(copyTimeout);
		};
	});
	$effect(() => {
		if (publication?.status !== 'active') return;
		const start = Date.now(),
			server = Date.parse(publication.serverTime);
		const timer = setInterval(() => {
			now = server + Date.now() - start;
			if (Date.parse(publication?.expiresAt ?? '') <= now) clearInterval(timer);
		}, 1000);
		return () => clearInterval(timer);
	});
	async function preview(operation: 'create' | 'update') {
		if (!thread || !publication || busy) return;
		const ticket = generation;
		busy = true;
		notice = '';
		try {
			const next = await chatStore.reviewSharing(
				thread.id,
				publication,
				includeCanvas,
				operation,
				hours
			);
			if (ticket === generation) {
				review = { ...next, operation };
				dialogRef?.scrollTo(0, 0);
			}
		} catch {
			if (ticket === generation)
				notice =
					'Review unavailable. Wait for generation to finish or reopen sharing to check access.';
		} finally {
			if (ticket === generation) busy = false;
		}
	}
	async function change(action: ShareAction) {
		if (!thread || busy || !publication || ((action === 'create' || action === 'renew') && !valid))
			return;
		const ticket = generation;
		busy = true;
		revoked = false;
		notice = '';
		copied = false;
		const id = thread.id;
		try {
			const next = await chatStore.updateSharing(
				id,
				action,
				hours,
				publication,
				includeCanvas,
				review?.confirmation
			);
			if (ticket !== generation) return;
			if (next) apply(next);
			else {
				publication = {
					...publication,
					status: 'none',
					shareId: null,
					publicationId: null,
					expiresAt: null
				};
				revoked = true;
				includeCanvas = false;
			}
		} catch {
			if (ticket !== generation) return;
			if (action === 'update' || action === 'create') {
				review = undefined;
				notice =
					action === 'create'
						? 'Publication not confirmed. Review the conversation again.'
						: 'Update not confirmed. Review the latest snapshot again.';
			} else toast.error('Failed to ' + action + ' share link');
			try {
				const current = await api.get<Publication>('/api/threads/' + id + '/share');
				if (ticket === generation) apply(current);
			} catch {
				if (ticket === generation) {
					publication = undefined;
					failure = true;
				}
			}
		} finally {
			if (ticket === generation) busy = false;
		}
	}
	async function copyLink() {
		if (!shareUrl || busy) return;
		const ticket = generation,
			value = shareUrl;
		copied = false;
		try {
			await navigator.clipboard.writeText(value);
		} catch {
			toast.error('Failed to copy link');
			return;
		}
		if (ticket !== generation || value !== shareUrl) return;
		copied = true;
		clearTimeout(copyTimeout);
		copyTimeout = setTimeout(() => (copied = false), 2000);
	}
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

		{#if notice}<p role="alert">{notice}</p>{/if}
		{#if failure}
			<p role="alert">Sharing settings are unavailable. Reopen to try again.</p>
		{:else if !publication}
			<div class="share-loading"><Spinner size="sm" />Checking access…</div>
		{:else if review && (review.operation === 'create' || active)}
			{@const proposal = review}
			{@const creating = proposal.operation === 'create'}
			<h3>Review snapshot</h3>
			<p class="share-hint">
				{#if creating}
					Anyone with the link will be able to read this snapshot for {hours ??
						publication.policy.defaultHours} hours. Check the content before sharing. Later edits stay
					private.
				{:else}Anyone with the current link will see the proposed content immediately. The address
					and expiry stay the same. Removed content may already have been copied.{/if}
			</p>
			<strong
				>{proposal.changes.filter((c) => c.status === 'Added').length} added · {proposal.changes.filter(
					(c) => c.status === 'Changed'
				).length} changed · {proposal.changes.filter((c) => c.status === 'Removed').length} removed</strong
			>
			<section class="review" aria-label="Proposed public content">
				{#if !creating && proposal.previousTitle !== proposal.title}<p>
						Previous title · {proposal.previousTitle ?? 'Untitled conversation'}
					</p>{/if}
				<h4>{proposal.title ?? 'Untitled conversation'}</h4>
				{#each proposal.changes as item, n (n)}
					<details open={item.status !== 'Unchanged'}>
						<summary
							>{item.status} · {(item.after ?? item.before)?.role === 'user'
								? 'User'
								: 'Assistant'}</summary
						>
						{#if item.before && item.status !== 'Unchanged'}<b>Previously public</b
							>{@render material(item.before)}{/if}
						{#if item.after}<b>Proposed</b>{@render material(item.after)}{/if}
					</details>
				{/each}
			</section>
			<div class="choices">
				<Button variant="secondary" disabled={busy} onclick={() => (review = undefined)}
					>Cancel</Button
				>
				<Button variant="primary" disabled={busy} onclick={() => change(proposal.operation)}
					>{creating ? 'Confirm publication' : 'Confirm update'}</Button
				>
			</div>
		{:else}
			{#if revoked}<p class="share-revoked" role="status">
					Link revoked. This conversation is no longer shared.
				</p>{/if}
			{#if publication.status === 'disabled'}
				<p class="share-hint">
					Public sharing is disabled by policy or unavailable for this conversation.
				</p>
			{:else}
				<p class="share-hint">
					Anyone with the link can read a snapshot of the current branch, including its title and
					reactions. Check for confidential text. Files stay private. Later changes stay private
					until you update the snapshot.
				</p>
				{#if active}
					<div class="share-url-row">
						<input
							type="text"
							class="share-url-input"
							value={shareUrl}
							readonly
							aria-label="Share URL"
							onclick={(e) => e.currentTarget.select()}
						/>
						<Button variant="primary" size="sm" disabled={busy} onclick={copyLink}
							>{copied ? 'Copied!' : 'Copy'}</Button
						>
					</div>
					<p class="share-hint">
						<strong>Active</strong> · Expires {new Date(publication.expiresAt!).toLocaleString()} · {remaining >=
						3600
							? Math.floor(remaining / 3600) + 'h ' + Math.floor((remaining % 3600) / 60) + 'm'
							: remaining >= 60
								? Math.ceil(remaining / 60) + ' min'
								: remaining + 's'} left
					</p>
				{:else if publication.status !== 'none'}<p role="status">
						Link expired. Create a new link to share again.
					</p>{/if}
				<label class="share-hint"
					><input type="checkbox" bind:checked={includeCanvas} disabled={busy} /> Include Canvas source
					as read-only text</label
				>
				{#if active}
					<div class="choices">
						<Button variant="secondary" size="sm" disabled={busy} onclick={() => preview('update')}
							>Update snapshot</Button
						>
						{#if publication.snapshot}<span class="share-hint"
								>Captured {new Date(publication.snapshot.capturedAt).toLocaleString()}</span
							>{/if}
					</div>
				{/if}
				<label class="lifetime"
					>{active ? 'Extend by' : 'Link lifetime'} (hours)
					<input
						type="number"
						min="1"
						max="8760"
						step="1"
						bind:value={hours}
						disabled={busy}
						placeholder={'Default · ' + publication.policy.defaultHours + ' hours'}
					/></label
				>
				<p class="share-hint">
					{valid
						? 'Default ' + publication.policy.defaultHours + ' hours · Maximum 365 days remaining.'
						: 'Enter a whole number from 1 to 8760.'}
				</p>
				{#if active}
					<div class="choices">
						<Button
							variant="secondary"
							size="sm"
							disabled={busy ||
								!valid ||
								remaining + (hours ?? publication.policy.defaultHours) * 3600 > 8760 * 3600}
							onclick={() => change('renew')}>Extend link</Button
						>
						<Button variant="secondary" size="sm" disabled={busy} onclick={() => change('reissue')}
							>Replace link</Button
						>
					</div>
					<p class="share-hint">
						Replacing keeps the snapshot and expiration time, and invalidates the old link
						immediately. Revoking stops future access. Copies already received cannot be recalled.
					</p>
				{:else}<Button variant="primary" disabled={busy || !valid} onclick={() => preview('create')}
						>Review publication</Button
					>{/if}
			{/if}
			{#if publication.publicationId && (active || publication.status === 'disabled')}
				<button type="button" class="revoke-link" disabled={busy} onclick={() => change('revoke')}
					>Revoke link</button
				>
			{/if}
		{/if}

		{#if !review || !active}<div class="share-actions">
				<Button variant="secondary" size="sm" onclick={onclose}>Done</Button>
			</div>{/if}
	</div>
{/if}

{#snippet material(message: SharedChatMessage)}
	<pre>{message.content}</pre>
	{#if message.finishReason === 'partial'}<small>Partial answer</small>{/if}
	{#each message.reactions as reaction, i (i)}{reaction.emoji}{/each}
	{#each message.canvases ?? [] as canvas, i (i)}<h4>
			{canvas.title || 'Canvas'} · v{canvas.version}
		</h4>
		<pre>{canvas.content}</pre>{/each}
{/snippet}

<style>
	.review {
		max-height: 45dvh;
		min-height: 9rem;
		overflow: auto;
		overflow-wrap: anywhere;
		font-size: var(--font-size-sm);
		padding: var(--space-2);
		background: var(--color-surface-sunken);
		border-radius: var(--radius-md);
	}
	.review pre {
		white-space: pre-wrap;
		font: inherit;
		margin: var(--space-2) 0;
	}
	.review summary {
		cursor: pointer;
		padding: var(--space-2) 0;
	}
	.review details {
		border-top: 1px solid var(--color-border);
	}

	.choices {
		display: flex;
		gap: var(--space-2);
		flex-wrap: wrap;
	}
	.lifetime {
		display: grid;
		gap: var(--space-1);
		font-size: var(--font-size-sm);
	}
	.lifetime input {
		background: var(--color-surface-sunken);
		color: var(--color-text-primary);
		padding: var(--space-2);
		border: 1px solid var(--color-border);
		border-radius: var(--radius-md);
		min-width: 0;
	}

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
		max-height: 90dvh;
		overflow: auto;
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
