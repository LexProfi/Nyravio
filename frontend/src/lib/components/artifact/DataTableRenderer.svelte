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
	import { onDestroy } from 'svelte';
	import {
		parseTableContent,
		filterRows,
		sortRows,
		paginateRows,
		exportAsCsv,
		exportAsJson,
		exportAsTabSeparated,
		type SortDirection
	} from '#lib/artifact/table-utils.ts';

	const PAGE_SIZE = 50;

	let {
		content,
		isStreaming
	}: {
		content: string;
		isStreaming: boolean;
	} = $props();

	let sortColumn = $state<number | null>(null);
	let sortDirection = $state<SortDirection>(null);
	let searchQuery = $state('');
	let currentPage = $state(0);
	let copied = $state(false);
	let copyTimeout: ReturnType<typeof setTimeout> | null = null;
	let showExportMenu = $state(false);

	const parsed = $derived.by(() => {
		try {
			return { data: parseTableContent(content), error: null };
		} catch (e) {
			return { data: null, error: e instanceof Error ? e.message : 'Failed to parse table data' };
		}
	});

	const filtered = $derived(parsed.data ? filterRows(parsed.data.rows, searchQuery) : []);

	const sorted = $derived(
		sortColumn !== null ? sortRows(filtered, sortColumn, sortDirection) : filtered
	);

	const paginated = $derived(paginateRows(sorted, currentPage, PAGE_SIZE));

	const totalRows = $derived(filtered.length);

	$effect(() => {
		// Reset to first page when filter changes
		void searchQuery;
		currentPage = 0;
	});

	onDestroy(() => {
		if (copyTimeout) clearTimeout(copyTimeout);
	});

	function toggleSort(colIndex: number) {
		if (sortColumn === colIndex) {
			if (sortDirection === 'asc') {
				sortDirection = 'desc';
			} else if (sortDirection === 'desc') {
				sortColumn = null;
				sortDirection = null;
			} else {
				sortDirection = 'asc';
			}
		} else {
			sortColumn = colIndex;
			sortDirection = 'asc';
		}
		currentPage = 0;
	}

	function copyTsv() {
		if (!parsed.data) return;
		const tsv = exportAsTabSeparated(parsed.data.columns, sorted);
		navigator.clipboard.writeText(tsv).catch(() => {});
		copied = true;
		showExportMenu = false;
		if (copyTimeout) clearTimeout(copyTimeout);
		copyTimeout = setTimeout(() => {
			copied = false;
		}, 2000);
	}

	function downloadFile(filename: string, mimeType: string, data: string) {
		const blob = new Blob([data], { type: `${mimeType};charset=utf-8` });
		const url = URL.createObjectURL(blob);
		const a = document.createElement('a');
		a.href = url;
		a.download = filename;
		a.click();
		URL.revokeObjectURL(url);
	}

	function downloadCsv() {
		if (!parsed.data) return;
		downloadFile('table.csv', 'text/csv', exportAsCsv(parsed.data.columns, sorted));
		showExportMenu = false;
	}

	function downloadJson() {
		if (!parsed.data) return;
		downloadFile('table.json', 'application/json', exportAsJson(parsed.data.columns, sorted));
		showExportMenu = false;
	}
</script>

<div class="table-renderer">
	<div class="table-header">
		<span class="table-label">Data Table</span>
		<div class="header-actions">
			{#if parsed.data && parsed.data.columns.length > 0}
				<div class="search-wrapper">
					<svg
						class="search-icon"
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
						<circle cx="11" cy="11" r="8" />
						<line x1="21" y1="21" x2="16.65" y2="16.65" />
					</svg>
					<input
						type="text"
						class="search-input"
						placeholder="Filter rows..."
						bind:value={searchQuery}
						aria-label="Filter table rows"
					/>
				</div>
				<div class="export-dropdown">
					<button
						type="button"
						class="header-action-btn"
						onclick={() => (showExportMenu = !showExportMenu)}
						aria-label="Export options"
						aria-expanded={showExportMenu}
					>
						<svg
							width="13"
							height="13"
							viewBox="0 0 24 24"
							fill="none"
							stroke="currentColor"
							stroke-width="2"
							stroke-linecap="round"
							stroke-linejoin="round"
							aria-hidden="true"
						>
							<path d="M21 15v4a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2v-4" />
							<polyline points="7 10 12 15 17 10" />
							<line x1="12" y1="15" x2="12" y2="3" />
						</svg>
						Export
					</button>
					{#if showExportMenu}
						<!-- svelte-ignore a11y_no_static_element_interactions -->
						<div class="export-menu" onmousedown={(e) => e.stopPropagation()}>
							<button type="button" class="export-menu-item" onclick={downloadCsv}>
								Download CSV
							</button>
							<button type="button" class="export-menu-item" onclick={downloadJson}>
								Download JSON
							</button>
							<button type="button" class="export-menu-item" onclick={copyTsv}>
								Copy as TSV
							</button>
						</div>
					{/if}
				</div>
			{/if}
			<button
				type="button"
				class="header-action-btn"
				onclick={copyTsv}
				aria-label={copied ? 'Copied' : 'Copy table'}
			>
				{#if copied}
					<svg
						width="13"
						height="13"
						viewBox="0 0 24 24"
						fill="none"
						stroke="currentColor"
						stroke-width="2"
						stroke-linecap="round"
						stroke-linejoin="round"
						aria-hidden="true"
					>
						<polyline points="20 6 9 17 4 12" />
					</svg>
					Copied
				{:else}
					<svg
						width="13"
						height="13"
						viewBox="0 0 24 24"
						fill="none"
						stroke="currentColor"
						stroke-width="2"
						stroke-linecap="round"
						stroke-linejoin="round"
						aria-hidden="true"
					>
						<rect x="9" y="9" width="13" height="13" rx="2" ry="2" />
						<path d="M5 15H4a2 2 0 0 1-2-2V4a2 2 0 0 1 2-2h9a2 2 0 0 1 2 2v1" />
					</svg>
					Copy
				{/if}
			</button>
		</div>
	</div>

	{#if parsed.error}
		<div class="error-container">
			<div class="error-message">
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
					<circle cx="12" cy="12" r="10" />
					<line x1="12" y1="8" x2="12" y2="12" />
					<line x1="12" y1="16" x2="12.01" y2="16" />
				</svg>
				<span>Failed to parse table data: {parsed.error}</span>
			</div>
			<pre class="error-raw">{content}</pre>
		</div>
	{:else if parsed.data && parsed.data.columns.length > 0}
		<div class="table-content">
			<table>
				<thead>
					<tr>
						{#each parsed.data.columns as col, colIdx (colIdx)}
							<th>
								<button
									type="button"
									class="sort-btn"
									onclick={() => toggleSort(colIdx)}
									aria-label="Sort by {col}"
								>
									<span class="col-name">{col}</span>
									<span class="sort-indicator" aria-hidden="true">
										{#if sortColumn === colIdx && sortDirection === 'asc'}
											<svg
												width="10"
												height="10"
												viewBox="0 0 24 24"
												fill="none"
												stroke="currentColor"
												stroke-width="2.5"><polyline points="18 15 12 9 6 15" /></svg
											>
										{:else if sortColumn === colIdx && sortDirection === 'desc'}
											<svg
												width="10"
												height="10"
												viewBox="0 0 24 24"
												fill="none"
												stroke="currentColor"
												stroke-width="2.5"><polyline points="6 9 12 15 18 9" /></svg
											>
										{:else}
											<svg
												width="10"
												height="10"
												viewBox="0 0 24 24"
												fill="none"
												stroke="currentColor"
												stroke-width="2"
												opacity="0.3"><polyline points="18 15 12 9 6 15" /></svg
											>
										{/if}
									</span>
								</button>
							</th>
						{/each}
					</tr>
				</thead>
				<tbody>
					{#each paginated.pageRows as row, rowIdx (rowIdx)}
						<tr>
							<!-- eslint-disable-next-line @typescript-eslint/no-unused-vars -->
							{#each parsed.data.columns as _col, colIdx (colIdx)}
								<td>{colIdx < row.length ? row[colIdx] : ''}</td>
							{/each}
						</tr>
					{/each}
					{#if paginated.pageRows.length === 0}
						<tr>
							<td colspan={parsed.data.columns.length} class="empty-cell">
								{searchQuery ? 'No matching rows' : 'No data'}
							</td>
						</tr>
					{/if}
				</tbody>
			</table>
			{#if isStreaming}
				<div class="streaming-bar">
					<span class="streaming-cursor" aria-hidden="true" aria-live="off"></span>
					<span class="streaming-text">Loading data...</span>
				</div>
			{/if}
		</div>

		{#if paginated.totalPages > 1}
			<div class="pagination">
				<span class="page-info">{totalRows} row{totalRows !== 1 ? 's' : ''}</span>
				<div class="page-controls">
					<button
						type="button"
						class="page-btn"
						onclick={() => (currentPage = 0)}
						disabled={currentPage === 0}
						aria-label="First page"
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
							><polyline points="11 17 6 12 11 7" /><polyline points="18 17 13 12 18 7" /></svg
						>
					</button>
					<button
						type="button"
						class="page-btn"
						onclick={() => (currentPage = Math.max(0, currentPage - 1))}
						disabled={currentPage === 0}
						aria-label="Previous page"
					>
						<svg
							width="12"
							height="12"
							viewBox="0 0 24 24"
							fill="none"
							stroke="currentColor"
							stroke-width="2"
							stroke-linecap="round"
							stroke-linejoin="round"><polyline points="15 18 9 12 15 6" /></svg
						>
					</button>
					<span class="page-label">
						{currentPage + 1} / {paginated.totalPages}
					</span>
					<button
						type="button"
						class="page-btn"
						onclick={() => (currentPage = Math.min(paginated.totalPages - 1, currentPage + 1))}
						disabled={currentPage >= paginated.totalPages - 1}
						aria-label="Next page"
					>
						<svg
							width="12"
							height="12"
							viewBox="0 0 24 24"
							fill="none"
							stroke="currentColor"
							stroke-width="2"
							stroke-linecap="round"
							stroke-linejoin="round"><polyline points="9 18 15 12 9 6" /></svg
						>
					</button>
					<button
						type="button"
						class="page-btn"
						onclick={() => (currentPage = paginated.totalPages - 1)}
						disabled={currentPage >= paginated.totalPages - 1}
						aria-label="Last page"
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
							><polyline points="13 17 18 12 13 7" /><polyline points="6 17 11 12 6 7" /></svg
						>
					</button>
				</div>
			</div>
		{/if}
	{:else if parsed.data}
		<div class="empty-container">
			<p>Empty table — no columns or rows found.</p>
		</div>
	{/if}
</div>

<!-- svelte-ignore a11y_no_static_element_interactions -->
{#if showExportMenu}
	<div class="export-overlay" onclick={() => (showExportMenu = false)} onkeydown={() => {}}></div>
{/if}

<style>
	.table-renderer {
		display: flex;
		flex-direction: column;
		height: 100%;
		overflow: hidden;
	}

	.table-header {
		display: flex;
		flex-wrap: wrap;
		align-items: center;
		justify-content: space-between;
		padding: var(--space-2) var(--space-3);
		border-bottom: 1px solid var(--color-border-subtle);
		font-size: var(--font-size-xs);
		color: var(--color-text-secondary);
		font-weight: var(--font-weight-medium);
		flex-shrink: 0;
		gap: var(--space-2);
	}

	.table-label {
		color: var(--color-text-tertiary);
		flex-shrink: 0;
	}

	.header-actions {
		display: flex;
		flex-wrap: wrap;
		align-items: center;
		gap: var(--space-1);
	}

	.search-wrapper {
		position: relative;
		display: flex;
		align-items: center;
	}

	.search-icon {
		position: absolute;
		left: var(--space-1_5);
		color: var(--color-text-disabled);
		pointer-events: none;
	}

	.search-input {
		width: 140px;
		padding: var(--space-1) var(--space-2) var(--space-1) var(--space-6);
		border: 1px solid var(--color-border-subtle);
		border-radius: var(--radius-sm);
		background: var(--color-surface);
		color: var(--color-text-primary);
		font-size: var(--font-size-xs);
		font-family: var(--font-sans);
		outline: none;
		transition: border-color var(--duration-fast) var(--ease-out);
	}

	.search-input::placeholder {
		color: var(--color-text-disabled);
	}

	.search-input:focus {
		border-color: var(--color-border-focus);
	}

	.export-dropdown {
		position: relative;
	}

	.export-menu {
		position: absolute;
		top: 100%;
		right: 0;
		margin-top: var(--space-1);
		background: var(--color-surface-elevated);
		border: 1px solid var(--color-border-default);
		border-radius: var(--radius-md);
		box-shadow: var(--shadow-md);
		z-index: var(--z-dropdown);
		min-width: 140px;
		overflow: hidden;
	}

	.export-menu-item {
		display: block;
		width: 100%;
		padding: var(--space-1_5) var(--space-3);
		border: none;
		background: none;
		color: var(--color-text-primary);
		font-size: var(--font-size-xs);
		font-family: var(--font-sans);
		text-align: left;
		cursor: pointer;
		transition: background-color var(--duration-fast) var(--ease-out);
	}

	.export-menu-item:hover {
		background: var(--color-state-hover-bg);
	}

	.export-overlay {
		position: fixed;
		inset: 0;
		z-index: calc(var(--z-dropdown) - 1);
	}

	.header-action-btn {
		display: flex;
		align-items: center;
		gap: var(--space-1);
		padding: var(--space-1) var(--space-2);
		border: none;
		background: none;
		color: var(--color-text-secondary);
		cursor: pointer;
		font-size: var(--font-size-xs);
		border-radius: var(--radius-sm);
		font-family: var(--font-sans);
		transition:
			background-color var(--duration-fast) var(--ease-out),
			color var(--duration-fast) var(--ease-out);
	}

	.header-action-btn:hover {
		background: var(--color-state-hover-bg);
		color: var(--color-text-primary);
	}

	.header-action-btn:focus-visible {
		outline: 2px solid var(--color-border-focus);
		outline-offset: 2px;
	}

	.error-container {
		flex: 1;
		overflow: auto;
		padding: var(--space-4);
	}

	.error-message {
		display: flex;
		align-items: center;
		gap: var(--space-2);
		padding: var(--space-2) var(--space-3);
		background: var(--color-feedback-error-bg);
		color: var(--color-feedback-error-fg);
		border-radius: var(--radius-md);
		font-size: var(--font-size-sm);
		margin-bottom: var(--space-3);
	}

	.error-raw {
		margin: 0;
		padding: var(--space-3);
		font-family: var(--font-mono);
		font-size: var(--font-size-sm);
		line-height: var(--line-height-relaxed);
		color: var(--color-text-secondary);
		white-space: pre-wrap;
		word-break: break-word;
		background: var(--color-surface-sunken);
		border-radius: var(--radius-md);
	}

	.empty-container {
		flex: 1;
		display: flex;
		align-items: center;
		justify-content: center;
		color: var(--color-text-tertiary);
		font-size: var(--font-size-sm);
	}

	.table-content {
		flex: 1;
		overflow: auto;
	}

	table {
		width: 100%;
		border-collapse: collapse;
		font-size: var(--font-size-sm);
	}

	thead {
		position: sticky;
		top: 0;
		z-index: 1;
	}

	th {
		background: var(--color-surface-sunken);
		border-bottom: 1px solid var(--color-border-default);
		padding: 0;
		text-align: left;
		font-weight: var(--font-weight-semibold);
	}

	.sort-btn {
		display: flex;
		align-items: center;
		gap: var(--space-1);
		width: 100%;
		padding: var(--space-1_5) var(--space-2);
		border: none;
		background: none;
		color: var(--color-text-primary);
		font-size: var(--font-size-sm);
		font-weight: var(--font-weight-semibold);
		font-family: var(--font-sans);
		cursor: pointer;
		text-align: left;
		white-space: nowrap;
		transition: background-color var(--duration-fast) var(--ease-out);
	}

	.sort-btn:hover {
		background: var(--color-state-hover-bg);
	}

	.sort-btn:focus-visible {
		outline: 2px solid var(--color-border-focus);
		outline-offset: -2px;
	}

	.col-name {
		overflow: hidden;
		text-overflow: ellipsis;
	}

	.sort-indicator {
		flex-shrink: 0;
		display: flex;
		align-items: center;
	}

	td {
		padding: var(--space-1_5) var(--space-2);
		border-bottom: 1px solid var(--color-border-subtle);
		color: var(--color-text-primary);
		white-space: pre-wrap;
		min-width: 10ch;
		overflow-wrap: break-word;

		max-width: 300px;
	}

	tbody tr:hover {
		background: var(--color-state-hover-bg);
	}

	.empty-cell {
		text-align: center;
		color: var(--color-text-tertiary);
		font-style: italic;
		white-space: normal;
		max-width: none;
	}

	.streaming-bar {
		display: flex;
		align-items: center;
		gap: var(--space-2);
		padding: var(--space-2) var(--space-3);
		border-top: 1px solid var(--color-border-subtle);
		font-size: var(--font-size-xs);
		color: var(--color-text-tertiary);
	}

	.streaming-text {
		font-style: italic;
	}

	.streaming-cursor {
		display: inline-block;
		width: 2px;
		height: 1em;
		background: var(--color-accent-base);
		vertical-align: text-bottom;
		animation: blink 1s step-end infinite;
	}

	.pagination {
		display: flex;
		align-items: center;
		justify-content: space-between;
		padding: var(--space-2) var(--space-3);
		border-top: 1px solid var(--color-border-subtle);
		font-size: var(--font-size-xs);
		color: var(--color-text-secondary);
		flex-shrink: 0;
	}

	.page-info {
		color: var(--color-text-tertiary);
	}

	.page-controls {
		display: flex;
		align-items: center;
		gap: var(--space-1);
	}

	.page-label {
		padding: 0 var(--space-1);
		min-width: 48px;
		text-align: center;
	}

	.page-btn {
		display: flex;
		align-items: center;
		justify-content: center;
		width: 24px;
		height: 24px;
		padding: 0;
		border: 1px solid var(--color-border-subtle);
		border-radius: var(--radius-sm);
		background: var(--color-surface);
		color: var(--color-text-secondary);
		cursor: pointer;
		transition:
			background-color var(--duration-fast) var(--ease-out),
			color var(--duration-fast) var(--ease-out),
			border-color var(--duration-fast) var(--ease-out);
	}

	.page-btn:hover:not(:disabled) {
		background: var(--color-state-hover-bg);
		color: var(--color-text-primary);
		border-color: var(--color-border-default);
	}

	.page-btn:disabled {
		opacity: 0.4;
		cursor: not-allowed;
	}

	.page-btn:focus-visible {
		outline: 2px solid var(--color-border-focus);
		outline-offset: 2px;
	}

	@keyframes blink {
		0%,
		100% {
			opacity: 1;
		}
		50% {
			opacity: 0;
		}
	}
</style>
