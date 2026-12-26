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
	import { goto } from '$app/navigation';
	import { reducedMotionStore } from '#lib/stores/reducedMotion.svelte.ts';
	import { searchStore } from '#lib/search/store.svelte.ts';
	import { highlightSnippet, type ConversationSearchResult } from '#lib/search/types.ts';
	import { formatRelativeTime } from '#lib/utils/time.ts';
	import { projectStore } from '#lib/projects/store.svelte.ts';
	import SearchModalSkeleton from './SearchModalSkeleton.svelte';

	let { open, onclose }: { open: boolean; onclose: () => void } = $props();

	let inputRef: HTMLInputElement | undefined = $state();
	let dialogRef: HTMLDivElement | undefined = $state();
	let resultsRef: HTMLDivElement | undefined = $state();
	let previouslyFocused: Element | null = null;
	let debounceTimer: ReturnType<typeof setTimeout> | undefined;

	const transitionDuration = $derived(reducedMotionStore.active ? 0 : 150);

	const availableProjects = $derived(projectStore.projects.filter((p) => !p.archived));

	$effect(() => {
		if (open) {
			previouslyFocused = document.activeElement;
			searchStore.open();
			requestAnimationFrame(() => inputRef?.focus());
		} else {
			if (debounceTimer) clearTimeout(debounceTimer);
			if (previouslyFocused && 'focus' in previouslyFocused) {
				(previouslyFocused as HTMLElement).focus?.();
			}
			previouslyFocused = null;
		}
	});

	$effect(() => {
		if (!open) return;

		function handleKeydown(e: KeyboardEvent) {
			if (e.key === 'Tab' && dialogRef) {
				const elements = Array.from(
					dialogRef.querySelectorAll<HTMLElement>(
						'button:not(:disabled), input:not(:disabled), select:not(:disabled), [href], [tabindex]:not([tabindex="-1"])'
					)
				).filter((el) => el.getClientRects().length > 0);
				const first = elements[0],
					last = elements[elements.length - 1];
				if (
					first &&
					last &&
					(e.shiftKey ? document.activeElement === first : document.activeElement === last)
				) {
					e.preventDefault();
					(e.shiftKey ? last : first).focus();
				}
				return;
			}
			if (e.key === 'Escape') {
				e.preventDefault();
				e.stopPropagation();
				handleClose();
				return;
			}

			if (
				e.isComposing ||
				e.target instanceof HTMLSelectElement ||
				e.target instanceof HTMLButtonElement
			)
				return;

			if (e.key === 'ArrowDown') {
				e.preventDefault();
				searchStore.selectNext();
				scrollSelectedIntoView();
				return;
			}

			if (e.key === 'ArrowUp') {
				e.preventDefault();
				searchStore.selectPrev();
				scrollSelectedIntoView();
				return;
			}

			if (e.key === 'Enter') {
				e.preventDefault();
				const result = searchStore.results[searchStore.selectedIndex];
				if (result) {
					selectResult(result);
				}
				return;
			}
		}

		document.addEventListener('keydown', handleKeydown, true);
		return () => document.removeEventListener('keydown', handleKeydown, true);
	});

	function handleClose() {
		if (debounceTimer) clearTimeout(debounceTimer);
		searchStore.close();
		onclose();
	}

	function handleInput(e: Event) {
		const value = (e.target as HTMLInputElement).value;
		searchStore.setQuery(value);

		if (debounceTimer) clearTimeout(debounceTimer);
		debounceTimer = setTimeout(() => {
			searchStore.executeSearch();
		}, 300);
	}

	function handleProjectChange(e: Event) {
		if (debounceTimer) clearTimeout(debounceTimer);
		const value = (e.target as HTMLSelectElement).value;
		searchStore.setProjectFilter(value || null);
	}

	function selectResult(result: ConversationSearchResult) {
		if (searchStore.isLoading || !searchStore.results.includes(result)) return;
		const { threadId, messageId, projectId } = result;
		searchStore.addToHistory(searchStore.query);
		handleClose();
		goto(`/chat/${encodeURIComponent(threadId)}`, {
			state: { conversationHit: { threadId, messageId, projectId } }
		});
	}

	function selectHistoryEntry(q: string) {
		searchStore.setQuery(q);
		if (inputRef) inputRef.value = q;
		if (debounceTimer) clearTimeout(debounceTimer);
		searchStore.executeSearch();
	}

	function scrollSelectedIntoView() {
		requestAnimationFrame(() => {
			const selected = resultsRef?.querySelector('[data-selected="true"]');
			if (selected) {
				selected.scrollIntoView({ block: 'nearest' });
			}
		});
	}

	const showHistory = $derived(
		!searchStore.query.trim() &&
			searchStore.searchHistory.length > 0 &&
			!searchStore.isLoading &&
			searchStore.results.length === 0
	);

	const showEmpty = $derived(
		searchStore.query.trim().length >= 2 &&
			!searchStore.isLoading &&
			!searchStore.error &&
			searchStore.results.length === 0
	);

	const showResults = $derived(searchStore.results.length > 0 && !searchStore.isLoading);

	const showIdleHint = $derived(
		!searchStore.query.trim() && searchStore.searchHistory.length === 0 && !searchStore.isLoading
	);
</script>

{#if open}
	<div
		class="search-backdrop"
		onclick={handleClose}
		onkeydown={() => {}}
		role="presentation"
		transition:fade={{ duration: transitionDuration }}
	></div>

	<div
		class="search-container"
		bind:this={dialogRef}
		role="dialog"
		aria-modal="true"
		aria-label="Search conversations"
		transition:fly={{ y: -8, duration: transitionDuration }}
	>
		<div class="search-input-row">
			<svg
				class="search-icon"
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
				<circle cx="11" cy="11" r="8" /><line x1="21" y1="21" x2="16.65" y2="16.65" />
			</svg>
			<input
				bind:this={inputRef}
				type="text"
				class="search-input"
				placeholder="Search conversations..."
				value={searchStore.query}
				oninput={handleInput}
				role="combobox"
				aria-label="Search query"
				aria-expanded={showResults}
				aria-controls="search-results"
				aria-activedescendant={showResults
					? `search-result-${searchStore.selectedIndex}`
					: undefined}
				autocomplete="off"
				spellcheck="false"
			/>
			{#if availableProjects.length > 0}
				<select
					class="search-project-filter"
					onchange={handleProjectChange}
					aria-label="Filter by project"
				>
					<option value="">All projects</option>
					{#each availableProjects as project (project.id)}
						<option value={project.id}>{project.name}</option>
					{/each}
				</select>
			{/if}
		</div>

		<div
			class="search-body"
			id="search-results"
			bind:this={resultsRef}
			role="listbox"
			aria-label="Search results"
		>
			{#if searchStore.isLoading}
				<SearchModalSkeleton />
			{:else if searchStore.error}
				<div class="search-state" role="alert">
					<p class="search-state-text">Search is temporarily unavailable.</p>
					<p class="search-state-hint">{searchStore.error}</p>
				</div>
			{:else if showResults}
				<div class="search-total">
					<span
						>Showing {searchStore.results.length} result{searchStore.results.length === 1
							? ''
							: 's'}</span
					>
				</div>
				{#each searchStore.results as result, i (result.threadId)}
					<!-- svelte-ignore a11y_click_events_have_key_events -->
					<div
						id="search-result-{i}"
						class="search-result-item"
						class:search-result-selected={i === searchStore.selectedIndex}
						data-selected={i === searchStore.selectedIndex}
						role="option"
						tabindex="-1"
						aria-selected={i === searchStore.selectedIndex}
						onclick={() => selectResult(result)}
					>
						<div class="result-title">{result.title || 'Untitled conversation'}</div>
						<div class="result-snippet">
							<!-- eslint-disable-next-line svelte/no-at-html-tags -->
							{@html highlightSnippet(result.snippet, searchStore.query)}
						</div>
						<div class="result-meta">
							<span class="result-time">{formatRelativeTime(result.updatedAt)}</span>
							{#if result.projectId}
								{@const project = projectStore.projects.find((p) => p.id === result.projectId)}
								{#if project}
									<span class="result-project">{project.name}</span>
								{/if}
							{/if}
						</div>
					</div>
				{/each}
			{:else if showEmpty}
				<div class="search-state">
					<p class="search-state-text">No results for &ldquo;{searchStore.query.trim()}&rdquo;</p>
					<p class="search-state-hint">Try different terms or broaden your search.</p>
				</div>
			{:else if showHistory}
				<div class="search-history">
					<div class="search-history-header">
						<span>Recent searches</span>
						<button
							type="button"
							class="search-history-clear"
							onclick={() => searchStore.clearHistory()}>Clear all</button
						>
					</div>
					{#each searchStore.searchHistory as entry (entry.query)}
						<div class="search-history-item">
							<button
								type="button"
								class="search-history-query"
								onclick={() => selectHistoryEntry(entry.query)}
							>
								<svg
									width="14"
									height="14"
									viewBox="0 0 24 24"
									fill="none"
									stroke="currentColor"
									stroke-width="2"
									stroke-linecap="round"
									stroke-linejoin="round"
									aria-hidden="true"
								>
									<polyline points="1 4 1 10 7 10" />
									<path d="M3.51 15a9 9 0 1 0 2.13-9.36L1 10" />
								</svg>
								<span>{entry.query}</span>
							</button>
							<button
								type="button"
								class="search-history-remove"
								onclick={() => searchStore.removeHistoryEntry(entry.query)}
								aria-label="Remove '{entry.query}' from history"
							>
								<svg
									width="12"
									height="12"
									viewBox="0 0 24 24"
									fill="none"
									stroke="currentColor"
									stroke-width="2"
									stroke-linecap="round"
									stroke-linejoin="round"
									aria-hidden="true"
								>
									<line x1="18" y1="6" x2="6" y2="18" /><line x1="6" y1="6" x2="18" y2="18" />
								</svg>
							</button>
						</div>
					{/each}
				</div>
			{:else if showIdleHint}
				<div class="search-state">
					<p class="search-state-text">Search all conversations</p>
					<p class="search-state-hint">Try a phrase for best results.</p>
				</div>
			{/if}
		</div>

		<div class="search-footer">
			<span class="search-kbd"><kbd>↑↓</kbd> navigate</span>
			<span class="search-kbd"><kbd>↵</kbd> open</span>
			<span class="search-kbd"><kbd>esc</kbd> close</span>
		</div>
	</div>
{/if}

<style>
	.search-backdrop {
		position: fixed;
		inset: 0;
		background-color: var(--color-overlay);
		z-index: var(--z-modal);
		backdrop-filter: blur(var(--blur-sm));
	}

	.search-container {
		position: fixed;
		top: 15vh;
		left: 50%;
		transform: translateX(-50%);
		width: calc(100% - var(--space-8));
		max-width: 640px;
		max-height: calc(70dvh);
		display: flex;
		flex-direction: column;
		background: var(--color-surface-elevated);
		border-radius: var(--radius-lg);
		box-shadow: var(--shadow-lg);
		z-index: calc(var(--z-modal) + 1);
		overflow: hidden;
	}

	.search-input-row {
		display: flex;
		align-items: center;
		gap: var(--space-2);
		padding: var(--space-3) var(--space-4);
		border-bottom: 1px solid var(--color-border-subtle);
	}

	.search-icon {
		flex-shrink: 0;
		color: var(--color-text-tertiary);
	}

	.search-input {
		flex: 1;
		border: none;
		background: transparent;
		color: var(--color-text-primary);
		font-family: var(--font-sans);
		font-size: var(--font-size-base);
		outline: none;
		min-width: 0;
	}

	.search-input::placeholder {
		color: var(--color-text-disabled);
	}

	.search-project-filter {
		flex-shrink: 0;
		padding: var(--space-1) var(--space-2);
		border: 1px solid var(--color-border-subtle);
		border-radius: var(--radius-sm);
		background: var(--color-surface);
		color: var(--color-text-secondary);
		font-family: var(--font-sans);
		font-size: var(--font-size-xs);
		cursor: pointer;
		max-width: 140px;
	}

	.search-project-filter:focus-visible {
		outline: 2px solid var(--color-border-focus);
		outline-offset: -2px;
	}

	.search-body {
		flex: 1;
		overflow-y: auto;
		min-height: 120px;
		max-height: calc(70dvh - 110px);
	}

	.search-total {
		padding: var(--space-2) var(--space-4);
		font-size: var(--font-size-xs);
		color: var(--color-text-tertiary);
		border-bottom: 1px solid var(--color-border-subtle);
	}

	.search-result-item {
		padding: var(--space-2_5) var(--space-4);
		cursor: pointer;
		transition: background-color var(--duration-fast) var(--ease-out);
	}

	.search-result-item:hover {
		background-color: var(--color-state-hover-bg);
	}

	.search-result-selected {
		background-color: var(--color-state-hover-bg);
	}

	.result-title {
		font-size: var(--font-size-sm);
		font-weight: var(--font-weight-medium);
		color: var(--color-text-primary);
		white-space: nowrap;
		overflow: hidden;
		text-overflow: ellipsis;
	}

	.result-snippet {
		font-size: var(--font-size-xs);
		color: var(--color-text-secondary);
		margin-top: var(--space-0_5);
		line-height: var(--leading-relaxed);
		display: -webkit-box;
		-webkit-line-clamp: 2;
		line-clamp: 2;
		-webkit-box-orient: vertical;
		overflow: hidden;
	}

	.result-snippet :global(mark) {
		background: var(--color-accent-subtle-bg);
		color: var(--color-accent);
		border-radius: 2px;
		padding: 0 2px;
	}

	.result-meta {
		display: flex;
		align-items: center;
		gap: var(--space-2);
		margin-top: var(--space-1);
		font-size: var(--font-size-xs);
		color: var(--color-text-tertiary);
	}

	.result-project {
		min-width: 0;
		overflow-wrap: anywhere;
		padding: 1px var(--space-1_5);
		border-radius: var(--radius-sm);
		background: var(--color-surface-sunken);
		font-size: var(--font-size-xs);
	}

	.search-state {
		display: flex;
		flex-direction: column;
		align-items: center;
		justify-content: center;
		padding: var(--space-8) var(--space-4);
		text-align: center;
	}

	.search-state-text {
		font-size: var(--font-size-sm);
		color: var(--color-text-secondary);
	}

	.search-state-hint {
		font-size: var(--font-size-xs);
		color: var(--color-text-tertiary);
		margin-top: var(--space-1);
	}

	.search-history {
		padding: var(--space-2) 0;
	}

	.search-history-header {
		display: flex;
		align-items: center;
		justify-content: space-between;
		padding: var(--space-1) var(--space-4) var(--space-2);
		font-size: var(--font-size-xs);
		color: var(--color-text-tertiary);
	}

	.search-history-clear {
		border: none;
		background: none;
		color: var(--color-text-tertiary);
		font-size: var(--font-size-xs);
		cursor: pointer;
		padding: var(--space-0_5) var(--space-1);
		border-radius: var(--radius-sm);
	}

	.search-history-clear:hover {
		color: var(--color-text-primary);
	}

	.search-history-item {
		display: flex;
		align-items: center;
		padding: 0 var(--space-2);
	}

	.search-history-query {
		flex: 1;
		display: flex;
		align-items: center;
		gap: var(--space-2);
		padding: var(--space-2) var(--space-2);
		border: none;
		background: none;
		color: var(--color-text-secondary);
		font-size: var(--font-size-sm);
		cursor: pointer;
		text-align: left;
		border-radius: var(--radius-sm);
		min-width: 0;
	}

	.search-history-query:hover {
		background-color: var(--color-state-hover-bg);
		color: var(--color-text-primary);
	}

	.search-history-query span {
		white-space: nowrap;
		overflow: hidden;
		text-overflow: ellipsis;
	}

	.search-history-remove {
		flex-shrink: 0;
		display: flex;
		align-items: center;
		justify-content: center;
		width: var(--space-6);
		height: var(--space-6);
		border: none;
		background: none;
		color: var(--color-text-disabled);
		cursor: pointer;
		border-radius: var(--radius-sm);
		opacity: 0;
	}

	.search-history-item:hover .search-history-remove {
		opacity: 1;
	}

	.search-history-remove:hover {
		color: var(--color-text-primary);
	}

	.search-history-remove:focus-visible {
		outline: 2px solid var(--color-border-focus);
		outline-offset: -2px;
		opacity: 1;
	}

	.search-footer {
		display: flex;
		align-items: center;
		gap: var(--space-4);
		padding: var(--space-2) var(--space-4);
		border-top: 1px solid var(--color-border-subtle);
		font-size: var(--font-size-xs);
		color: var(--color-text-disabled);
	}

	.search-kbd kbd {
		display: inline-block;
		padding: 0 var(--space-1);
		border: 1px solid var(--color-border-subtle);
		border-radius: var(--radius-sm);
		background: var(--color-surface);
		font-family: var(--font-sans);
		font-size: var(--font-size-xs);
		line-height: 1.5;
		margin-right: var(--space-0_5);
	}

	@media (prefers-reduced-motion: reduce) {
		.search-result-item {
			transition: none;
		}
	}
</style>
