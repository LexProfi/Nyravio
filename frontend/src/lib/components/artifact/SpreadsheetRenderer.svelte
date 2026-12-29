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
		displayCell,
		editedCell,
		serializeTable,
		sortRows,
		filterRows,
		exportAsCsv,
		exportAsJson,
		exportAsTabSeparated
	} from '#lib/artifact/table-utils.ts';
	import type { SortDirection, TableRow } from '#lib/artifact/table-utils.ts';

	let {
		content,
		isStreaming,
		readonly = false,
		isEditing = false,
		onstartedit,
		oncontentchange
	}: {
		content: string;
		isStreaming: boolean;
		readonly?: boolean;
		isEditing?: boolean;
		onstartedit?: () => void;
		oncontentchange?: (content: string) => void;
	} = $props();

	let sortColumn = $state<number | null>(null);
	let sortDirection = $state<SortDirection>(null);
	let filterQuery = $state('');
	let copied = $state(false);
	let copyTimeout: ReturnType<typeof setTimeout> | null = null;
	let showExportMenu = $state(false);
	let modified = $state(false);

	let editingCell = $state<{ row: number; col: number } | null>(null);
	let editValue = $state('');

	let columns = $state<string[]>([]);
	let rows = $state<TableRow[]>([]);
	let header = $state<TableRow | undefined>();
	let truncated = $state(false);
	let parseError = $state<string | null>(null);
	let conversion = $state(false);
	const MAX_ROWS = 10_000;
	const MAX_COLS = 500;

	$effect(() => {
		const raw = content;
		const streaming = isStreaming;
		// The parent retains the saved version while the local draft is being edited.
		if (isEditing) return;
		editingCell = null;
		modified = false;
		conversion = false;
		parseError = null;
		columns = [];
		rows = [];
		header = undefined;
		truncated = false;
		if (!raw.trim()) return;
		try {
			const data = parseTableContent(raw, MAX_ROWS, MAX_COLS);
			columns = data.columns;
			rows = data.rows;
			header = data.header;
			truncated = data.truncated;
		} catch (e) {
			if (!streaming)
				parseError = e instanceof Error ? e.message : 'Failed to parse spreadsheet data';
		}
	});
	const filteredRows = $derived(filterRows(rows, filterQuery));
	const displayRows = $derived(
		sortColumn !== null ? sortRows(filteredRows, sortColumn, sortDirection) : filteredRows
	);
	onDestroy(() => {
		if (copyTimeout) clearTimeout(copyTimeout);
	});

	function handleSort(colIndex: number) {
		if (sortColumn === colIndex) {
			if (sortDirection === 'asc') sortDirection = 'desc';
			else if (sortDirection === 'desc') {
				sortDirection = null;
				sortColumn = null;
			} else {
				sortDirection = 'asc';
			}
		} else {
			sortColumn = colIndex;
			sortDirection = 'asc';
		}
	}

	function startEdit(rowIndex: number, colIndex: number) {
		if (isStreaming || readonly || truncated) return;
		editingCell = { row: rowIndex, col: colIndex };
		editValue = displayCell(displayRows[rowIndex]?.[colIndex]);
	}

	function serializeContent() {
		return serializeTable({ columns, rows, header, truncated });
	}

	function commitEdit() {
		if (!editingCell || readonly || truncated || isStreaming) return;
		const origRowIndex = rows.indexOf(displayRows[editingCell.row]);
		if (origRowIndex >= 0 && origRowIndex < rows.length) {
			const newRow = [...rows[origRowIndex]];
			const previous = newRow[editingCell.col];
			if (displayCell(previous) !== editValue) {
				while (newRow.length <= editingCell.col) newRow.push('');
				const value = editedCell(previous, editValue);
				conversion =
					(typeof previous === 'number' || typeof previous === 'boolean') &&
					typeof value === 'string';
				newRow[editingCell.col] = value;
				rows[origRowIndex] = newRow;
				rows = [...rows];
				modified = true;
				onstartedit?.();
				oncontentchange?.(serializeContent());
			}
		}
		editingCell = null;
		editValue = '';
	}

	function cancelEdit() {
		editingCell = null;
		editValue = '';
	}

	function handleCellKeydown(e: KeyboardEvent) {
		if (e.key === 'Enter') {
			e.preventDefault();
			commitEdit();
		} else if (e.key === 'Escape') {
			cancelEdit();
		} else if (e.key === 'Tab') {
			e.preventDefault();
			const cell = editingCell;
			commitEdit();
			if (cell) {
				const nextCol = cell.col + 1;
				if (nextCol < columns.length) {
					startEdit(cell.row, nextCol);
				}
			}
		}
	}

	function addRow() {
		if (rows.length >= MAX_ROWS || truncated || readonly || isStreaming) return;
		const newRow = columns.map(() => '');
		rows = [...rows, newRow];
		modified = true;
		onstartedit?.();
		oncontentchange?.(serializeContent());
	}

	function addColumn() {
		if (columns.length >= MAX_COLS || truncated || readonly || isStreaming) return;
		let index = columns.length + 1;
		while (columns.includes(`Column ${index}`)) index++;
		const name = `Column ${index}`;
		if (header) header = [...header, name];
		columns = [...columns, name];
		rows = rows.map((r) => {
			const next = [...r];
			while (next.length < columns.length) next.push('');
			return next;
		});
		modified = true;
		onstartedit?.();
		oncontentchange?.(serializeContent());
	}

	function isNumeric(val: string): boolean {
		return val !== '' && !isNaN(Number(val));
	}

	function copySource() {
		navigator.clipboard.writeText(content).catch(() => {});
		copied = true;
		if (copyTimeout) clearTimeout(copyTimeout);
		copyTimeout = setTimeout(() => {
			copied = false;
		}, 2000);
	}

	function downloadCsv() {
		const csv = exportAsCsv(columns, displayRows);
		const blob = new Blob([csv], { type: 'text/csv;charset=utf-8' });
		const url = URL.createObjectURL(blob);
		const a = document.createElement('a');
		a.href = url;
		a.download = 'spreadsheet.csv';
		a.click();
		URL.revokeObjectURL(url);
		showExportMenu = false;
	}

	function downloadJson() {
		const json = exportAsJson(columns, displayRows);
		const blob = new Blob([json], { type: 'application/json;charset=utf-8' });
		const url = URL.createObjectURL(blob);
		const a = document.createElement('a');
		a.href = url;
		a.download = 'spreadsheet.json';
		a.click();
		URL.revokeObjectURL(url);
		showExportMenu = false;
	}

	function copyTsv() {
		const tsv = exportAsTabSeparated(columns, displayRows);
		navigator.clipboard.writeText(tsv).catch(() => {});
		showExportMenu = false;
	}

	function handleExportBlur(e: FocusEvent) {
		const related = e.relatedTarget as HTMLElement | null;
		if (!related?.closest('.export-menu')) {
			showExportMenu = false;
		}
	}
</script>

<div class="spreadsheet-renderer">
	<div class="spreadsheet-header">
		<span class="spreadsheet-label">
			Spreadsheet
			{#if modified}
				<span class="modified-badge" title="Unsaved changes">modified</span>
			{/if}
		</span>
		<div class="header-actions">
			{#if columns.length > 0 && !truncated}
				<input
					type="search"
					class="filter-input"
					placeholder="Filter..."
					bind:value={filterQuery}
					aria-label="Filter spreadsheet"
				/>
				<div class="export-wrapper">
					<button
						type="button"
						class="header-action-btn"
						onclick={() => (showExportMenu = !showExportMenu)}
						onblur={handleExportBlur}
						aria-label="Export spreadsheet"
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
						<div class="export-menu" onmousedown={(e) => e.preventDefault()}>
							<button type="button" class="export-menu-item" onclick={downloadCsv}>
								Download CSV
							</button>
							<button type="button" class="export-menu-item" onclick={downloadJson}>
								Download JSON
							</button>
							<div class="export-menu-divider"></div>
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
				onclick={copySource}
				aria-label={copied ? 'Copied' : 'Copy source'}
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

	{#if conversion}<p role="status">This value will be saved as text.</p>{/if}
	{#if parseError}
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
				<span>{parseError}</span>
			</div>
			<pre class="error-source"><code>{content}</code></pre>
		</div>
	{:else if columns.length > 0}
		<div class="table-container">
			{#if truncated}
				<div class="truncation-notice" aria-live="polite">
					Partial preview (up to {MAX_ROWS.toLocaleString()} rows and {MAX_COLS} columns). Editing and
					export disabled. Copy the full source instead.
				</div>
			{/if}
			<div class="table-scroll">
				<table class="spreadsheet-table">
					<thead>
						<tr>
							<th class="row-num-header">#</th>
							{#each columns as col, i (col)}
								<th class="col-header">
									<button
										type="button"
										class="col-sort-btn"
										onclick={() => handleSort(i)}
										aria-label="Sort by {col}"
									>
										<span class="col-name">{col}</span>
										{#if sortColumn === i}
											<span class="sort-indicator" aria-hidden="true">
												{sortDirection === 'asc' ? '▲' : sortDirection === 'desc' ? '▼' : ''}
											</span>
										{/if}
									</button>
								</th>
							{/each}
							{#if !isStreaming && !readonly && !truncated}
								<th class="add-col-header">
									<button
										type="button"
										class="add-btn"
										disabled={columns.length >= MAX_COLS}
										onclick={addColumn}
										aria-label="Add column"
									>
										+
									</button>
								</th>
							{/if}
						</tr>
						<tr class="filter-row">
							<td class="row-num-cell"></td>
							{#each columns as filterCol, i (filterCol)}
								<td class="filter-cell">
									<input
										type="text"
										class="col-filter-input"
										placeholder="Filter"
										aria-label="Filter column {filterCol}"
										oninput={(e) => {
											void i;
											filterQuery = (e.target as HTMLInputElement).value;
										}}
									/>
								</td>
							{/each}
							{#if !isStreaming && !readonly && !truncated}
								<td></td>
							{/if}
						</tr>
					</thead>
					<tbody>
						{#each displayRows as row, ri (ri)}
							<tr>
								<td class="row-num-cell">{ri + 1}</td>
								{#each columns as cellCol, ci (cellCol)}
									<td
										class="data-cell"
										class:numeric={isNumeric(displayCell(row[ci]))}
										ondblclick={() => startEdit(ri, ci)}
									>
										{#if editingCell?.row === ri && editingCell?.col === ci}
											<!-- svelte-ignore a11y_autofocus -->
											<input
												type="text"
												class="cell-editor"
												bind:value={editValue}
												onblur={commitEdit}
												onkeydown={handleCellKeydown}
												autofocus
											/>
										{:else}
											{displayCell(row[ci])}
										{/if}
									</td>
								{/each}
								{#if !isStreaming && !readonly && !truncated}
									<td></td>
								{/if}
							</tr>
						{/each}
					</tbody>
				</table>
			</div>
			{#if !isStreaming && !readonly && !truncated}
				<div class="add-row-bar">
					<button
						type="button"
						class="add-row-btn"
						disabled={rows.length >= MAX_ROWS}
						onclick={addRow}
						aria-label="Add row"
					>
						+ Add row
					</button>
				</div>
			{/if}
			{#if isStreaming}
				<div class="streaming-indicator" aria-live="polite">Generating...</div>
			{/if}
			<div class="table-info">
				{displayRows.length} row{displayRows.length !== 1 ? 's' : ''} × {columns.length} column{columns.length !==
				1
					? 's'
					: ''}
				{#if filterQuery}
					<span>(filtered from {rows.length})</span>
				{/if}
			</div>
		</div>
	{:else if isStreaming}
		<div class="loading-container">
			<div class="shimmer-block" aria-label="Loading spreadsheet..."></div>
			<span class="streaming-cursor" aria-hidden="true"></span>
		</div>
	{:else}
		<div class="empty-container">
			<p>No spreadsheet content</p>
		</div>
	{/if}
</div>

<style>
	.spreadsheet-renderer {
		display: flex;
		flex-direction: column;
		height: 100%;
		overflow: hidden;
	}

	.spreadsheet-header {
		display: flex;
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

	.spreadsheet-label {
		color: var(--color-text-tertiary);
		flex-shrink: 0;
		display: flex;
		align-items: center;
		gap: var(--space-2);
	}

	.modified-badge {
		font-size: 10px;
		padding: 1px 6px;
		background: var(--color-feedback-warning-bg);
		color: var(--color-feedback-warning-fg);
		border-radius: var(--radius-full);
		font-weight: var(--font-weight-normal);
	}

	.header-actions {
		display: flex;
		align-items: center;
		gap: var(--space-1);
		flex-wrap: wrap;
	}

	.filter-input {
		padding: var(--space-1) var(--space-2);
		border: 1px solid var(--color-border-subtle);
		border-radius: var(--radius-sm);
		background: var(--color-surface);
		color: var(--color-text-primary);
		font-size: var(--font-size-xs);
		font-family: var(--font-sans);
		width: 120px;
	}

	.filter-input:focus {
		outline: 2px solid var(--color-border-focus);
		outline-offset: -1px;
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

	.export-wrapper {
		position: relative;
	}

	.export-menu {
		position: absolute;
		top: 100%;
		right: 0;
		z-index: var(--z-dropdown, 100);
		margin-top: var(--space-1);
		padding: var(--space-1);
		background: var(--color-surface-elevated);
		border: 1px solid var(--color-border-subtle);
		border-radius: var(--radius-md);
		box-shadow: var(--shadow-md);
		min-width: 150px;
	}

	.export-menu-item {
		display: block;
		width: 100%;
		padding: var(--space-1_5) var(--space-2);
		border: none;
		background: none;
		color: var(--color-text-secondary);
		cursor: pointer;
		font-size: var(--font-size-xs);
		font-family: var(--font-sans);
		text-align: left;
		border-radius: var(--radius-sm);
		transition:
			background-color var(--duration-fast) var(--ease-out),
			color var(--duration-fast) var(--ease-out);
	}

	.export-menu-item:hover {
		background: var(--color-state-hover-bg);
		color: var(--color-text-primary);
	}

	.export-menu-item:focus-visible {
		outline: 2px solid var(--color-border-focus);
		outline-offset: -2px;
	}

	.export-menu-divider {
		height: 1px;
		background: var(--color-border-subtle);
		margin: var(--space-1) 0;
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

	.error-source {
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

	.table-container {
		flex: 1;
		display: flex;
		flex-direction: column;
		overflow: hidden;
	}

	.truncation-notice {
		font-size: var(--font-size-xs);
		color: var(--color-feedback-warning-fg);
		background: var(--color-feedback-warning-bg);
		padding: var(--space-1_5) var(--space-3);
		flex-shrink: 0;
	}

	.table-scroll {
		flex: 1;
		overflow: auto;
	}

	.spreadsheet-table {
		border-collapse: collapse;
		width: max-content;
		min-width: 100%;
		font-size: var(--font-size-sm);
		font-family: var(--font-sans);
	}

	.spreadsheet-table thead {
		position: sticky;
		top: 0;
		z-index: 2;
	}

	.row-num-header,
	.row-num-cell {
		width: 40px;
		min-width: 40px;
		text-align: center;
		color: var(--color-text-tertiary);
		background: var(--color-surface-sunken);
		border-right: 1px solid var(--color-border-subtle);
		font-size: var(--font-size-xs);
		padding: var(--space-1);
		user-select: none;
	}

	.col-header {
		background: var(--color-surface-sunken);
		border-bottom: 2px solid var(--color-border-subtle);
		border-right: 1px solid var(--color-border-subtle);
		padding: 0;
		white-space: nowrap;
		user-select: none;
	}

	.col-sort-btn {
		display: flex;
		align-items: center;
		gap: var(--space-1);
		width: 100%;
		padding: var(--space-1_5) var(--space-2);
		border: none;
		background: none;
		color: var(--color-text-primary);
		cursor: pointer;
		font-size: var(--font-size-xs);
		font-weight: var(--font-weight-medium);
		font-family: var(--font-sans);
		text-align: left;
	}

	.col-sort-btn:hover {
		background: var(--color-state-hover-bg);
	}

	.col-name {
		overflow: hidden;
		text-overflow: ellipsis;
	}

	.sort-indicator {
		font-size: 9px;
		flex-shrink: 0;
	}

	.add-col-header {
		background: var(--color-surface-sunken);
		border-bottom: 2px solid var(--color-border-subtle);
		width: 32px;
		padding: 0;
	}

	.add-btn {
		display: flex;
		align-items: center;
		justify-content: center;
		width: 100%;
		height: 100%;
		padding: var(--space-1);
		border: none;
		background: none;
		color: var(--color-text-tertiary);
		cursor: pointer;
		font-size: var(--font-size-sm);
	}

	.add-btn:hover {
		color: var(--color-text-primary);
		background: var(--color-state-hover-bg);
	}

	.filter-row td {
		background: var(--color-surface-sunken);
		border-bottom: 1px solid var(--color-border-subtle);
		padding: var(--space-0_5) var(--space-1);
	}

	.col-filter-input {
		width: 100%;
		padding: 2px var(--space-1);
		border: 1px solid var(--color-border-subtle);
		border-radius: var(--radius-sm);
		background: var(--color-surface);
		color: var(--color-text-primary);
		font-size: 11px;
		font-family: var(--font-sans);
	}

	.col-filter-input:focus {
		outline: 2px solid var(--color-border-focus);
		outline-offset: -1px;
	}

	.data-cell {
		padding: var(--space-1) var(--space-2);
		border-right: 1px solid var(--color-border-subtle);
		border-bottom: 1px solid var(--color-border-subtle);
		white-space: pre-wrap;
		min-width: 10ch;
		overflow-wrap: break-word;
		max-width: 300px;

		cursor: default;
		color: var(--color-text-primary);
	}

	.data-cell.numeric {
		text-align: right;
		font-family: var(--font-mono);
		font-size: var(--font-size-xs);
	}

	.data-cell:hover {
		background: var(--color-state-hover-bg);
	}

	.cell-editor {
		width: 100%;
		padding: 0;
		margin: -1px;
		border: 2px solid var(--color-accent-base);
		border-radius: 0;
		background: var(--color-surface);
		color: var(--color-text-primary);
		font-size: inherit;
		font-family: inherit;
		outline: none;
	}

	.row-num-header {
		border-bottom: 2px solid var(--color-border-subtle);
	}

	.add-row-bar {
		flex-shrink: 0;
		border-top: 1px solid var(--color-border-subtle);
		padding: var(--space-1) var(--space-2);
	}

	.add-row-btn {
		padding: var(--space-1) var(--space-2);
		border: 1px dashed var(--color-border-subtle);
		background: none;
		color: var(--color-text-tertiary);
		cursor: pointer;
		font-size: var(--font-size-xs);
		font-family: var(--font-sans);
		border-radius: var(--radius-sm);
		width: 100%;
	}

	.add-row-btn:hover {
		border-color: var(--color-border-default);
		color: var(--color-text-primary);
		background: var(--color-state-hover-bg);
	}

	.streaming-indicator {
		flex-shrink: 0;
		font-size: var(--font-size-xs);
		color: var(--color-text-tertiary);
		background: var(--color-surface-elevated);
		padding: var(--space-1) var(--space-3);
		border-top: 1px solid var(--color-border-subtle);
		text-align: center;
	}

	.table-info {
		flex-shrink: 0;
		font-size: var(--font-size-xs);
		color: var(--color-text-tertiary);
		padding: var(--space-1) var(--space-3);
		border-top: 1px solid var(--color-border-subtle);
	}

	.loading-container {
		flex: 1;
		display: flex;
		flex-direction: column;
		align-items: center;
		justify-content: center;
		gap: var(--space-3);
		padding: var(--space-4);
	}

	.shimmer-block {
		width: 80%;
		max-width: 500px;
		height: 200px;
		border-radius: var(--radius-md);
		background: linear-gradient(
			90deg,
			var(--color-surface-sunken) 25%,
			var(--color-surface-elevated) 50%,
			var(--color-surface-sunken) 75%
		);
		background-size: 200% 100%;
		animation: shimmer 1.5s ease-in-out infinite;
	}

	.empty-container {
		flex: 1;
		display: flex;
		align-items: center;
		justify-content: center;
		color: var(--color-text-tertiary);
		font-size: var(--font-size-sm);
	}

	.empty-container p {
		margin: 0;
	}

	.streaming-cursor {
		display: inline-block;
		width: 2px;
		height: 1em;
		background: var(--color-accent-base);
		vertical-align: text-bottom;
		animation: blink 1s step-end infinite;
	}

	@keyframes shimmer {
		0% {
			background-position: 200% 0;
		}
		100% {
			background-position: -200% 0;
		}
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
