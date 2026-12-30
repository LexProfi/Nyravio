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
	import { listCorpora } from '#lib/corpus/api.ts';
	import { SCOPE_LABELS } from '#lib/corpus/types.ts';
	import type { Corpus } from '#lib/corpus/types.ts';
	import { formatFileSize } from '#lib/upload/types.ts';
	import Button from './Button.svelte';

	const transitionDuration = $derived(reducedMotionStore.active ? 0 : 150);

	let {
		open,
		personal = false,
		boundCorpusIds,
		onclose,
		onbind
	}: {
		open: boolean;
		personal?: boolean;
		boundCorpusIds: string[];
		onclose: () => void;
		onbind: (corpusId: string) => Promise<void>;
	} = $props();

	let availableCorpora: Corpus[] = $state([]);
	let isLoading: boolean = $state(false);
	let searchQuery = $state('');
	let bindingCorpusId: string | null = $state(null);
	let dialogRef: HTMLDivElement | undefined = $state(undefined);

	const filtered = $derived.by(() => {
		const excluded = new Set(boundCorpusIds);
		const q = searchQuery.trim().toLowerCase();
		return availableCorpora.filter((c) => {
			if (excluded.has(c.id)) return false;
			if (q && !c.name.toLowerCase().includes(q)) return false;
			return true;
		});
	});

	$effect(() => {
		if (open) {
			searchQuery = '';
			bindingCorpusId = null;
			availableCorpora = [];
			isLoading = true;
			listCorpora({ scope: personal ? 'USER_PRIVATE' : 'TENANT_SHARED', size: 50 })
				.then((result) => {
					availableCorpora = result.content;
				})
				.catch(() => {
					availableCorpora = [];
				})
				.finally(() => {
					isLoading = false;
				});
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

	async function handleBind(corpusId: string) {
		if (bindingCorpusId) return;
		bindingCorpusId = corpusId;
		try {
			await onbind(corpusId);
			onclose();
		} catch {
			// error handled by caller via toast
		} finally {
			bindingCorpusId = null;
		}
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
		aria-labelledby="bind-collection-title"
		bind:this={dialogRef}
		transition:fly={{ y: 8, duration: transitionDuration }}
	>
		<h2 id="bind-collection-title" class="dialog-title">Link collection</h2>
		{#if personal}<p>
				Linking makes this collection searchable in your project chats. Other members need your
				separate permission.
			</p>{/if}

		<input
			type="text"
			class="search-input"
			placeholder={personal ? 'Search personal collections...' : 'Search shared collections...'}
			bind:value={searchQuery}
			autocomplete="off"
		/>

		<div class="corpus-list" role="listbox" aria-label="Available collections">
			{#if isLoading}
				<p class="list-status">Loading collections...</p>
			{:else if availableCorpora.length === 0}
				<p class="list-status">
					{personal ? 'No personal collections available.' : 'No shared collections available.'}
				</p>
			{:else if filtered.length === 0 && searchQuery.trim()}
				<p class="list-status">No matches for "{searchQuery.trim()}"</p>
			{:else if filtered.length === 0}
				<p class="list-status">All collections are already linked.</p>
			{:else}
				{#each filtered as corpus (corpus.id)}
					<button
						type="button"
						class="corpus-item"
						role="option"
						aria-selected="false"
						disabled={bindingCorpusId === corpus.id}
						onclick={() => handleBind(corpus.id)}
					>
						<div class="corpus-item-main">
							<span class="scope-dot scope-shared"></span>
							<span class="corpus-item-name">{corpus.name}</span>
							<span class="scope-label">{SCOPE_LABELS[corpus.scope]}</span>
						</div>
						<div class="corpus-item-meta">
							{#if bindingCorpusId === corpus.id}
								<span>Linking...</span>
							{:else}
								<span>
									{corpus.fileCount}
									{corpus.fileCount === 1 ? 'file' : 'files'}
								</span>
								<span class="meta-sep">&middot;</span>
								<span>{formatFileSize(corpus.totalSizeBytes)}</span>
							{/if}
						</div>
					</button>
				{/each}
			{/if}
		</div>

		<div class="dialog-actions">
			<Button variant="secondary" size="sm" onclick={onclose}>Cancel</Button>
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
		max-width: 480px;
		max-height: calc(100vh - var(--space-16));
		background: var(--color-surface-elevated);
		border-radius: var(--radius-lg);
		box-shadow: var(--shadow-lg);
		padding: var(--space-6);
		z-index: calc(var(--z-modal) + 1);
		display: flex;
		flex-direction: column;
		gap: var(--space-4);
		overflow: hidden;
	}

	.dialog-title {
		font-size: var(--font-size-lg);
		font-weight: var(--font-weight-semibold);
		color: var(--color-text-primary);
		margin: 0;
	}

	.search-input {
		width: 100%;
		padding: var(--space-2) var(--space-3);
		border: 1px solid var(--color-border-default);
		border-radius: var(--radius-md);
		background-color: var(--color-surface);
		color: var(--color-text-primary);
		font-family: var(--font-sans);
		font-size: var(--font-size-sm);
	}

	.search-input::placeholder {
		color: var(--color-text-disabled);
	}

	.search-input:focus {
		outline: none;
		border-color: var(--color-border-focus);
		box-shadow: 0 0 0 1px var(--color-border-focus);
	}

	.corpus-list {
		display: flex;
		flex-direction: column;
		gap: var(--space-0_5);
		overflow-y: auto;
		max-height: 320px;
		min-height: 80px;
	}

	.list-status {
		font-size: var(--font-size-sm);
		color: var(--color-text-tertiary);
		text-align: center;
		padding: var(--space-6) 0;
		margin: 0;
	}

	.corpus-item {
		display: flex;
		flex-direction: column;
		gap: var(--space-0_5);
		width: 100%;
		padding: var(--space-2_5) var(--space-3);
		border: none;
		border-radius: var(--radius-md);
		background: transparent;
		color: var(--color-text-primary);
		text-align: left;
		cursor: pointer;
		font-family: var(--font-sans);
		font-size: var(--font-size-sm);
		transition: background-color var(--duration-fast) var(--ease-out);
	}

	.corpus-item:hover:not(:disabled) {
		background: var(--color-state-hover-bg);
	}

	.corpus-item:focus-visible {
		outline: 2px solid var(--color-border-focus);
		outline-offset: -2px;
	}

	.corpus-item:disabled {
		opacity: 0.6;
		cursor: default;
	}

	.corpus-item-main {
		display: flex;
		align-items: center;
		gap: var(--space-2);
	}

	.corpus-item-name {
		flex: 1;
		min-width: 0;
		font-weight: var(--font-weight-medium);
		overflow: hidden;
		text-overflow: ellipsis;
		white-space: nowrap;
	}

	.scope-dot {
		width: 6px;
		height: 6px;
		border-radius: 50%;
		flex-shrink: 0;
	}

	.scope-dot.scope-shared {
		background-color: var(--color-feedback-success-fg);
	}

	.scope-label {
		font-size: var(--font-size-xs);
		color: var(--color-text-tertiary);
		flex-shrink: 0;
	}

	.corpus-item-meta {
		display: flex;
		align-items: center;
		gap: var(--space-1_5);
		font-size: var(--font-size-xs);
		color: var(--color-text-tertiary);
		padding-left: calc(6px + var(--space-2));
	}

	.meta-sep {
		color: var(--color-text-disabled);
	}

	.dialog-actions {
		display: flex;
		justify-content: flex-end;
		margin-top: var(--space-1);
	}

	@media (prefers-reduced-motion: reduce) {
		.corpus-item {
			transition: none;
		}
	}
</style>
