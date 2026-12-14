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
	import Spinner from './Spinner.svelte';
	import { corpusStore } from '#lib/corpus/store.svelte.ts';
	import { relevanceTier, RELEVANCE_LABELS } from '#lib/corpus/types.ts';
	import type { SemanticSearchHit } from '#lib/corpus/types.ts';
	import { highlightSnippet } from '#lib/search/types.ts';

	interface Props {
		corpusId: string;
		disabled?: boolean;
	}

	let { corpusId, disabled = false }: Props = $props();

	let inputValue = $state('');
	let showDropdown = $state(false);
	let debounceTimer: ReturnType<typeof setTimeout> | null = null;

	function handleInput(e: Event) {
		const input = e.target as HTMLInputElement;
		inputValue = input.value;
		if (debounceTimer) clearTimeout(debounceTimer);
		if (!inputValue.trim()) {
			corpusStore.clearSearch();
			return;
		}
		debounceTimer = setTimeout(() => {
			corpusStore.semanticSearch(corpusId, inputValue);
		}, 400);
	}

	function handleKeydown(e: KeyboardEvent) {
		if (e.key === 'Escape') {
			handleClear();
		} else if (e.key === 'Enter') {
			e.preventDefault();
			if (debounceTimer) clearTimeout(debounceTimer);
			if (inputValue.trim()) {
				corpusStore.semanticSearch(corpusId, inputValue);
			}
		}
	}

	function handleClear() {
		inputValue = '';
		if (debounceTimer) clearTimeout(debounceTimer);
		corpusStore.clearSearch();
	}

	function handleFocus() {
		showDropdown = true;
	}

	function handleBlur() {
		setTimeout(() => {
			showDropdown = false;
		}, 200);
	}

	function executeSearch(query: string) {
		inputValue = query;
		corpusStore.semanticSearch(corpusId, query);
		showDropdown = false;
	}

	function navigateToFile(hit: SemanticSearchHit) {
		const el = document.querySelector(`[data-file-id="${CSS.escape(hit.fileId)}"]`);
		if (el) {
			el.scrollIntoView({ behavior: 'smooth', block: 'center' });
			if (el instanceof HTMLElement) el.click();
		}
	}
</script>

<div class="semantic-search">
	<div class="semantic-search-input-wrap">
		<svg
			class="semantic-search-icon"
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
			<circle cx="11" cy="11" r="8" />
			<line x1="21" y1="21" x2="16.65" y2="16.65" />
		</svg>
		<input
			class="semantic-search-input"
			type="search"
			placeholder="Search documents..."
			value={inputValue}
			oninput={handleInput}
			onkeydown={handleKeydown}
			onfocus={handleFocus}
			onblur={handleBlur}
			{disabled}
			aria-label="Search documents in this collection"
		/>
		{#if inputValue}
			<button
				type="button"
				class="semantic-search-clear"
				onclick={handleClear}
				aria-label="Clear search">&times;</button
			>
		{/if}
	</div>

	{#if showDropdown && corpusStore.recentSearches.length > 0 && !inputValue}
		<div class="semantic-search-recents" role="list" aria-label="Recent searches">
			<span class="recents-label">Recent searches</span>
			{#each corpusStore.recentSearches as q (q)}
				<button type="button" class="recent-item" onclick={() => executeSearch(q)}>
					<svg
						width="12"
						height="12"
						viewBox="0 0 24 24"
						fill="none"
						stroke="currentColor"
						stroke-width="2"
						aria-hidden="true"
					>
						<polyline points="1 4 1 10 7 10" />
						<path d="M3.51 15a9 9 0 1 0 2.13-9.36L1 10" />
					</svg>
					<span>{q}</span>
				</button>
			{/each}
		</div>
	{/if}

	{#if corpusStore.isSearching}
		<div class="semantic-search-loading">
			<Spinner size="sm" />
			<span>Searching...</span>
		</div>
	{/if}

	{#if corpusStore.searchStatus === 'partial'}
		<div class="semantic-search-empty" role="status">Some search results may be missing.</div>
	{:else if corpusStore.searchStatus === 'unavailable'}
		<div class="semantic-search-empty" role="status">Search is temporarily unavailable.</div>
	{/if}
	{#if corpusStore.searchResults.length > 0}
		<div class="semantic-search-results">
			<span class="results-count"
				>{corpusStore.searchTotal} result{corpusStore.searchTotal === 1 ? '' : 's'}</span
			>
			{#each corpusStore.searchResults as hit (hit.chunkId)}
				<button type="button" class="search-hit" onclick={() => navigateToFile(hit)}>
					<div class="hit-header">
						<span class="hit-filename">{hit.fileName}</span>
						{#if hit.similarity != null}
							<span class="hit-relevance relevance-{relevanceTier(hit.similarity)}">
								{RELEVANCE_LABELS[relevanceTier(hit.similarity)]}
							</span>
						{:else}
							<span class="hit-relevance">Text match</span>
						{/if}
					</div>
					<!-- eslint-disable-next-line svelte/no-at-html-tags -->
					<p class="hit-excerpt">{@html highlightSnippet(hit.textContent, inputValue)}</p>
				</button>
			{/each}
		</div>
	{:else if !corpusStore.isSearching && corpusStore.semanticSearchQuery && corpusStore.searchTotal === 0 && corpusStore.searchStatus !== 'unavailable'}
		<div class="semantic-search-empty">No matching passages found</div>
	{/if}
</div>

<style>
	.semantic-search {
		display: flex;
		flex-direction: column;
		gap: var(--space-2);
		position: relative;
	}

	.semantic-search-input-wrap {
		display: flex;
		align-items: center;
		gap: var(--space-2);
		padding: var(--space-2) var(--space-3);
		border: 1px solid var(--color-border-default);
		border-radius: var(--radius-md);
		background: var(--color-surface-elevated);
		transition: border-color var(--duration-fast) var(--ease-out);
	}

	.semantic-search-input-wrap:focus-within {
		border-color: var(--color-border-focus);
		box-shadow: 0 0 0 1px var(--color-border-focus);
	}

	.semantic-search-icon {
		color: var(--color-text-tertiary);
		flex-shrink: 0;
	}

	.semantic-search-input {
		flex: 1;
		border: none;
		background: none;
		font-size: var(--font-size-sm);
		color: var(--color-text-primary);
		outline: none;
		min-width: 0;
	}

	.semantic-search-input::placeholder {
		color: var(--color-text-disabled);
	}

	.semantic-search-input:disabled {
		opacity: 0.5;
		cursor: not-allowed;
	}

	.semantic-search-clear {
		display: flex;
		align-items: center;
		justify-content: center;
		width: var(--space-6);
		height: var(--space-6);
		border: none;
		background: none;
		color: var(--color-text-tertiary);
		cursor: pointer;
		font-size: var(--font-size-base);
		flex-shrink: 0;
		border-radius: var(--radius-sm);
	}

	.semantic-search-clear:hover {
		color: var(--color-text-primary);
		background: var(--color-state-hover-bg);
	}

	.semantic-search-recents {
		display: flex;
		flex-direction: column;
		gap: var(--space-0_5);
		padding: var(--space-2);
		border: 1px solid var(--color-border-subtle);
		border-radius: var(--radius-md);
		background: var(--color-surface-elevated);
		box-shadow: var(--shadow-md);
	}

	.recents-label {
		font-size: var(--font-size-xs);
		color: var(--color-text-tertiary);
		padding: var(--space-1) var(--space-2);
		font-weight: var(--font-weight-medium);
	}

	.recent-item {
		display: flex;
		align-items: center;
		gap: var(--space-2);
		padding: var(--space-1_5) var(--space-2);
		border: none;
		background: none;
		color: var(--color-text-secondary);
		font-size: var(--font-size-sm);
		cursor: pointer;
		border-radius: var(--radius-sm);
		text-align: left;
	}

	.recent-item:hover {
		background: var(--color-state-hover-bg);
		color: var(--color-text-primary);
	}

	.semantic-search-loading {
		display: flex;
		align-items: center;
		gap: var(--space-2);
		padding: var(--space-2);
		font-size: var(--font-size-xs);
		color: var(--color-text-tertiary);
	}

	.semantic-search-results {
		display: flex;
		flex-direction: column;
		gap: var(--space-1_5);
	}

	.results-count {
		font-size: var(--font-size-xs);
		color: var(--color-text-tertiary);
		padding: var(--space-0_5) 0;
	}

	.search-hit {
		display: flex;
		flex-direction: column;
		gap: var(--space-1);
		padding: var(--space-2_5) var(--space-3);
		border: 1px solid var(--color-border-subtle);
		border-radius: var(--radius-md);
		background: var(--color-surface);
		cursor: pointer;
		text-align: left;
		font-family: inherit;
		transition:
			border-color var(--duration-fast) var(--ease-out),
			background-color var(--duration-fast) var(--ease-out);
	}

	.search-hit:hover {
		border-color: var(--color-border-default);
		background: var(--color-state-hover-bg);
	}

	.search-hit:focus-visible {
		outline: 2px solid var(--color-border-focus);
		outline-offset: 2px;
	}

	.hit-header {
		display: flex;
		align-items: center;
		justify-content: space-between;
		gap: var(--space-2);
	}

	.hit-filename {
		font-size: var(--font-size-xs);
		font-weight: var(--font-weight-medium);
		color: var(--color-text-primary);
		overflow: hidden;
		text-overflow: ellipsis;
		white-space: nowrap;
		min-width: 0;
	}

	.hit-relevance {
		font-size: var(--font-size-xs);
		padding: var(--space-0_5) var(--space-1_5);
		border-radius: var(--radius-full);
		white-space: nowrap;
		flex-shrink: 0;
	}

	.relevance-high {
		color: var(--color-feedback-success-fg);
		background: color-mix(in srgb, var(--color-feedback-success-fg) 12%, transparent);
	}

	.relevance-medium {
		color: var(--color-accent-emphasis);
		background: var(--color-accent-subtle-bg);
	}

	.relevance-low {
		color: var(--color-text-tertiary);
		background: var(--color-surface-elevated);
		border: 1px solid var(--color-border-subtle);
	}

	.hit-excerpt {
		font-size: var(--font-size-xs);
		color: var(--color-text-secondary);
		line-height: var(--leading-relaxed);
		margin: 0;
		display: -webkit-box;
		-webkit-line-clamp: 3;
		line-clamp: 3;
		-webkit-box-orient: vertical;
		overflow: hidden;
	}

	.hit-excerpt :global(mark) {
		background: color-mix(in srgb, var(--color-accent-base) 25%, transparent);
		color: inherit;
		border-radius: 2px;
		padding: 0 1px;
	}

	.semantic-search-empty {
		font-size: var(--font-size-sm);
		color: var(--color-text-tertiary);
		text-align: center;
		padding: var(--space-4);
	}

	@media (prefers-reduced-motion: reduce) {
		.semantic-search-input-wrap,
		.search-hit {
			transition: none;
		}
	}
</style>
