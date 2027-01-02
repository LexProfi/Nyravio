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
	import {
		searchSettings,
		addRecentSearch,
		getRecentSearches,
		getTabLabels,
		type GroupedResults,
		type HighlightSpan
	} from '#lib/stores/settingsSearch.svelte.ts';

	let {
		onNavigate,
		availableTabs
	}: {
		onNavigate: (tab: string) => void;
		availableTabs: string[];
	} = $props();

	let query = $state('');
	let inputEl: HTMLInputElement | undefined = $state();
	let isFocused = $state(false);

	const results: GroupedResults[] = $derived(searchSettings(query, availableTabs));
	const hasQuery = $derived(query.trim().length > 0);
	const recentSearches = $derived(getRecentSearches());
	const showRecentDropdown = $derived(isFocused && !hasQuery && recentSearches.length > 0);
	const tabLabels = getTabLabels();

	function handleKeydown(e: KeyboardEvent) {
		if (e.key === 'Escape') {
			e.preventDefault();
			if (hasQuery) {
				query = '';
			} else {
				inputEl?.blur();
			}
		}
	}

	function handleGlobalKeydown(e: KeyboardEvent) {
		if ((e.ctrlKey || e.metaKey) && e.key === '/') {
			e.preventDefault();
			inputEl?.focus();
		}
	}

	function handleResultClick(tab: string) {
		if (hasQuery) {
			addRecentSearch(query);
		}
		query = '';
		onNavigate(tab);
	}

	function handleRecentClick(term: string) {
		query = term;
	}

	function handleFocus() {
		isFocused = true;
	}

	function handleBlur() {
		// Delay to allow click events on dropdown items
		setTimeout(() => {
			isFocused = false;
		}, 150);
	}

	function handleInput(e: Event) {
		query = (e.target as HTMLInputElement).value;
	}

	$effect(() => {
		if (typeof window === 'undefined') return;
		window.addEventListener('keydown', handleGlobalKeydown);
		return () => window.removeEventListener('keydown', handleGlobalKeydown);
	});

	function renderHighlight(spans: HighlightSpan[]): string {
		return spans
			.map((s) =>
				s.match ? `<mark class="search-highlight">${escapeHtml(s.text)}</mark>` : escapeHtml(s.text)
			)
			.join('');
	}

	function escapeHtml(text: string): string {
		return text
			.replace(/&/g, '&amp;')
			.replace(/</g, '&lt;')
			.replace(/>/g, '&gt;')
			.replace(/"/g, '&quot;');
	}
</script>

<div class="settings-search" role="search" aria-label="Settings search">
	<div class="search-input-wrapper">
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
			<circle cx="11" cy="11" r="8" />
			<path d="m21 21-4.3-4.3" />
		</svg>
		<input
			bind:this={inputEl}
			type="search"
			class="search-input"
			placeholder="Search settings... (Ctrl+/)"
			value={query}
			oninput={handleInput}
			onkeydown={handleKeydown}
			onfocus={handleFocus}
			onblur={handleBlur}
			role="combobox"
			aria-label="Search settings"
			aria-expanded={hasQuery || showRecentDropdown}
			aria-controls="settings-search-results"
			autocomplete="off"
		/>
		{#if hasQuery}
			<button
				type="button"
				class="clear-btn"
				onclick={() => (query = '')}
				aria-label="Clear search"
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
					<path d="M18 6 6 18" />
					<path d="m6 6 12 12" />
				</svg>
			</button>
		{/if}
	</div>

	{#if showRecentDropdown}
		<div class="search-dropdown" role="listbox" aria-label="Recent searches">
			<div class="dropdown-header">Recent searches</div>
			{#each recentSearches as term (term)}
				<button
					type="button"
					class="recent-item"
					role="option"
					aria-selected="false"
					onclick={() => handleRecentClick(term)}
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
						<path d="M3 12a9 9 0 1 0 9-9 9.75 9.75 0 0 0-6.74 2.74L3 8" />
						<path d="M3 3v5h5" />
					</svg>
					<span>{term}</span>
				</button>
			{/each}
		</div>
	{/if}

	{#if hasQuery}
		<div
			id="settings-search-results"
			class="search-results"
			role="region"
			aria-label="Search results"
			aria-live="polite"
		>
			{#if results.length === 0}
				<div class="no-results">
					<p class="no-results-text">No settings match "<strong>{query}</strong>"</p>
					<p class="no-results-hint">Try a different search term, or browse:</p>
					<div class="browse-groups">
						{#each availableTabs as tabId (tabId)}
							<button
								type="button"
								class="browse-link"
								onclick={() => {
									query = '';
									onNavigate(tabId);
								}}
							>
								{tabLabels[tabId] ?? tabId}
							</button>
						{/each}
					</div>
				</div>
			{:else}
				{#each results as group (group.tab)}
					<div class="result-group">
						<h3 class="result-group-title">{group.tabLabel}</h3>
						{#each group.results as result (result.entry.label)}
							<button
								type="button"
								class="result-item"
								onclick={() => handleResultClick(group.tab)}
							>
								<!-- eslint-disable svelte/no-at-html-tags -- Content is escaped via escapeHtml() -->
								<div class="result-label">
									{@html renderHighlight(result.highlights.label)}
								</div>
								<div class="result-description">
									{@html renderHighlight(result.highlights.description)}
								</div>
								<div class="result-section">
									{@html renderHighlight(result.highlights.section)}
								</div>
								<!-- eslint-enable svelte/no-at-html-tags -->
							</button>
						{/each}
					</div>
				{/each}
			{/if}
		</div>
	{/if}
</div>

<style>
	.settings-search {
		position: relative;
		margin-bottom: 0;
	}

	.search-input-wrapper {
		display: flex;
		align-items: center;
		gap: var(--space-2);
		padding: var(--space-2) var(--space-3);
		border: 1px solid var(--color-border-default);
		border-radius: var(--radius-md);
		background: var(--color-surface-elevated);
		transition: border-color var(--duration-fast) var(--ease-out);
	}

	.search-input-wrapper:focus-within {
		border-color: var(--color-border-focus);
		outline: 1px solid var(--color-border-focus);
	}

	.search-icon {
		flex-shrink: 0;
		color: var(--color-text-tertiary);
	}

	.search-input {
		flex: 1;
		border: none;
		background: none;
		font-family: var(--font-sans);
		font-size: var(--font-size-sm);
		color: var(--color-text-primary);
		outline: none;
		min-width: 0;
	}

	.search-input::placeholder {
		color: var(--color-text-disabled);
	}

	.search-input::-webkit-search-cancel-button {
		display: none;
	}

	.clear-btn {
		flex-shrink: 0;
		display: flex;
		align-items: center;
		justify-content: center;
		width: 20px;
		height: 20px;
		border: none;
		background: var(--color-bg-tertiary);
		border-radius: var(--radius-sm);
		color: var(--color-text-tertiary);
		cursor: pointer;
		transition:
			background var(--duration-fast) var(--ease-out),
			color var(--duration-fast) var(--ease-out);
	}

	.clear-btn:hover {
		background: var(--color-bg-hover);
		color: var(--color-text-secondary);
	}

	.search-dropdown {
		position: absolute;
		top: 100%;
		left: 0;
		right: 0;
		margin-top: var(--space-1);
		background: var(--color-surface-elevated);
		border: 1px solid var(--color-border-default);
		border-radius: var(--radius-md);
		box-shadow: var(--shadow-md);
		z-index: 10;
		max-height: min(55dvh, 26rem);
		overflow: auto;
		overscroll-behavior: contain;
	}

	.dropdown-header {
		padding: var(--space-2) var(--space-3);
		font-size: var(--font-size-xs);
		color: var(--color-text-tertiary);
		font-weight: var(--font-weight-medium);
		text-transform: uppercase;
		letter-spacing: 0.05em;
	}

	.recent-item {
		display: flex;
		align-items: center;
		gap: var(--space-2);
		width: 100%;
		padding: var(--space-2) var(--space-3);
		border: none;
		background: none;
		font-family: var(--font-sans);
		font-size: var(--font-size-sm);
		color: var(--color-text-secondary);
		cursor: pointer;
		text-align: left;
		transition: background var(--duration-fast) var(--ease-out);
	}

	.recent-item:hover {
		background: var(--color-bg-hover);
	}

	.search-results {
		margin-top: var(--space-3);
	}

	.no-results {
		text-align: center;
		padding: var(--space-6) 0;
	}

	.no-results-text {
		font-size: var(--font-size-sm);
		color: var(--color-text-secondary);
		margin: 0 0 var(--space-2);
	}

	.no-results-hint {
		font-size: var(--font-size-xs);
		color: var(--color-text-tertiary);
		margin: 0 0 var(--space-3);
	}

	.browse-groups {
		display: flex;
		flex-wrap: wrap;
		justify-content: center;
		gap: var(--space-2);
	}

	.browse-link {
		padding: var(--space-1) var(--space-3);
		border: 1px solid var(--color-border-default);
		border-radius: var(--radius-full);
		background: var(--color-surface-elevated);
		font-family: var(--font-sans);
		font-size: var(--font-size-xs);
		color: var(--color-text-secondary);
		cursor: pointer;
		transition:
			background var(--duration-fast) var(--ease-out),
			border-color var(--duration-fast) var(--ease-out);
	}

	.browse-link:hover {
		background: var(--color-bg-hover);
		border-color: var(--color-border-hover);
	}

	.result-group {
		margin-bottom: var(--space-4);
	}

	.result-group-title {
		font-size: var(--font-size-xs);
		font-weight: var(--font-weight-semibold);
		color: var(--color-text-tertiary);
		text-transform: uppercase;
		letter-spacing: 0.05em;
		padding: 0 var(--space-2);
		margin: 0 0 var(--space-2);
	}

	.result-item {
		display: flex;
		flex-direction: column;
		gap: 2px;
		width: 100%;
		padding: var(--space-2) var(--space-3);
		border: none;
		border-radius: var(--radius-sm);
		background: none;
		font-family: var(--font-sans);
		cursor: pointer;
		text-align: left;
		transition: background var(--duration-fast) var(--ease-out);
	}

	.result-item:hover {
		background: var(--color-bg-hover);
	}

	.result-label {
		font-size: var(--font-size-sm);
		font-weight: var(--font-weight-medium);
		color: var(--color-text-primary);
	}

	.result-description {
		font-size: var(--font-size-xs);
		color: var(--color-text-tertiary);
	}

	.result-section {
		font-size: var(--font-size-xs);
		color: var(--color-text-disabled);
	}

	:global(.search-highlight) {
		background: var(--color-bg-warning);
		color: inherit;
		border-radius: 2px;
		padding: 0 1px;
	}

	@media (prefers-reduced-motion: reduce) {
		.search-input-wrapper,
		.clear-btn,
		.recent-item,
		.browse-link,
		.result-item {
			transition: none;
		}
	}
</style>
