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
	import { onMount } from 'svelte';
	import { goto } from '$app/navigation';
	import { toast } from 'svelte-sonner';
	import { memoryStore } from '#lib/memory/store.svelte.ts';
	import { KNOWN_CATEGORIES } from '#lib/memory/types.ts';
	import type {
		MemoryFact,
		SortOption,
		ScopeFilter,
		ImportPreviewResponse
	} from '#lib/memory/types.ts';
	import { HttpError } from '#lib/api/types.ts';
	import { formatTimestamp } from '#lib/utils/time.ts';
	import { displaySettingsStore } from '#lib/stores/displaySettings.svelte.ts';
	import Spinner from '#lib/components/Spinner.svelte';
	import Button from '#lib/components/Button.svelte';
	import ConfirmDialog from '#lib/components/ConfirmDialog.svelte';

	let showForm = $state(false);
	let editingFact: MemoryFact | null = $state(null);
	let formContent = $state('');
	let formCategory = $state('');
	let saving = $state(false);
	let deleteTarget: MemoryFact | null = $state(null);
	let showBatchDeleteConfirm = $state(false);
	let searchInput = $state('');
	let searchTimeout: ReturnType<typeof setTimeout> | undefined;

	// Import/export
	let showImportDialog = $state(false);
	let importFile: File | null = $state(null);
	let serverPreview: ImportPreviewResponse | null = $state(null);
	let allowResurrection = $state(false);
	let isImporting = $state(false);
	let isExporting = $state(false);

	const usagePercent = $derived(
		memoryStore.stats
			? Math.round((memoryStore.stats.totalFacts / memoryStore.stats.maxFacts) * 100)
			: 0
	);

	onMount(() => {
		memoryStore.loadFacts();
		memoryStore.loadStats();
	});

	function handleSearch() {
		clearTimeout(searchTimeout);
		searchTimeout = setTimeout(() => {
			memoryStore.setSearch(searchInput);
			memoryStore.loadFacts(0);
		}, 300);
	}

	function handleCategoryChange(e: Event) {
		const value = (e.target as HTMLSelectElement).value;
		memoryStore.setCategory(value);
		memoryStore.loadFacts(0);
	}

	function handleSortChange(e: Event) {
		const value = (e.target as HTMLSelectElement).value as SortOption;
		memoryStore.setSort(value);
		memoryStore.loadFacts(0);
	}

	function handlePageChange(page: number) {
		memoryStore.loadFacts(page);
	}

	function openCreateForm() {
		editingFact = null;
		formContent = '';
		formCategory = '';
		showForm = true;
	}

	function openEditForm(fact: MemoryFact) {
		editingFact = fact;
		formContent = fact.content;
		formCategory = fact.category;
		showForm = true;
	}

	function closeForm() {
		showForm = false;
		editingFact = null;
		formContent = '';
		formCategory = '';
	}

	async function handleSubmit() {
		if (!formContent.trim() || saving) return;
		saving = true;
		try {
			if (editingFact) {
				await memoryStore.updateFact(editingFact.id, {
					content: formContent.trim(),
					category: formCategory || undefined,
					expectedVersion: editingFact.version
				});
				toast.success('Fact updated');
			} else {
				await memoryStore.createFact({
					content: formContent.trim(),
					category: formCategory || undefined
				});
				toast.success('Fact created');
			}
			closeForm();
		} catch (err) {
			if (editingFact && err instanceof HttpError && err.status === 409) {
				toast.error(
					'This fact was modified elsewhere. Your draft is preserved — reload to see the latest version.'
				);
			} else {
				toast.error(editingFact ? 'Failed to update fact' : 'Failed to create fact');
			}
		} finally {
			saving = false;
		}
	}

	function handleDeleteRequest(fact: MemoryFact) {
		deleteTarget = fact;
	}

	async function confirmDelete() {
		if (!deleteTarget) return;
		try {
			await memoryStore.deleteFact(deleteTarget.id, deleteTarget.version);
			toast.success('Fact forgotten');
		} catch {
			toast.error('Failed to forget fact');
		}
		deleteTarget = null;
	}

	function cancelDelete() {
		deleteTarget = null;
	}

	async function handleBatchDelete() {
		showBatchDeleteConfirm = true;
	}

	async function confirmBatchDelete() {
		try {
			const result = await memoryStore.batchDelete();
			const parts: string[] = [];
			let forgottenCount = 0;
			let alreadyForgotten = 0;
			let notFound = 0;
			for (const outcome of Object.values(result.outcomes)) {
				if (outcome === 'FORGOTTEN') forgottenCount++;
				else if (outcome === 'ALREADY_FORGOTTEN') alreadyForgotten++;
				else if (outcome === 'NOT_FOUND') notFound++;
			}
			parts.push(`${forgottenCount} deleted`);
			if (alreadyForgotten) parts.push(`${alreadyForgotten} already deleted`);
			if (notFound) parts.push(`${notFound} not found`);
			toast.success(parts.join(', '));
		} catch {
			toast.error('Failed to forget selected facts');
		}
		showBatchDeleteConfirm = false;
	}

	function cancelBatchDelete() {
		showBatchDeleteConfirm = false;
	}

	// Import/export
	async function handleExport() {
		isExporting = true;
		try {
			const data = await memoryStore.exportMemories();
			const blob = new Blob([JSON.stringify(data, null, 2)], { type: 'application/json' });
			const url = URL.createObjectURL(blob);
			const exportDate = data.exportedAt
				? new Date(data.exportedAt).toISOString().slice(0, 10)
				: new Date().toISOString().slice(0, 10);
			const a = document.createElement('a');
			a.href = url;
			a.download = `nyravio-memories-${exportDate}.json`;
			a.click();
			URL.revokeObjectURL(url);
			toast.success(`Exported ${data.totalFacts} memories`);
		} catch {
			toast.error('Failed to export memories');
		} finally {
			isExporting = false;
		}
	}

	function openImportDialog() {
		importFile = null;
		serverPreview = null;
		allowResurrection = false;
		showImportDialog = true;
	}

	async function handleImportFileSelect(e: Event) {
		const input = e.target as HTMLInputElement;
		const file = input.files?.[0];
		if (!file) return;
		importFile = file;
		serverPreview = null;
		allowResurrection = false;
		isImporting = true;
		try {
			const text = await file.text();
			const data = JSON.parse(text);
			// Delegate all validation to the server preview endpoint
			const preview = await memoryStore.previewImport({
				version: data.version ?? 1,
				tenantId: data.tenantId,
				facts: data.facts ?? []
			});
			serverPreview = preview;
		} catch {
			toast.error('Failed to preview import — check the file format');
			importFile = null;
		} finally {
			isImporting = false;
		}
	}

	async function handleImport() {
		if (!serverPreview?.previewToken) {
			toast.error('No valid preview — please re-select the file');
			return;
		}
		if (serverPreview.expiresAt && new Date(serverPreview.expiresAt).getTime() < Date.now()) {
			toast.error('Preview expired — please re-select the file');
			serverPreview = null;
			importFile = null;
			return;
		}
		isImporting = true;
		try {
			const result = await memoryStore.confirmImport(serverPreview.previewToken, allowResurrection);
			let msg = result.message;
			if (result.skipped) {
				const parts: string[] = [];
				if (result.skippedDuplicate) parts.push(`${result.skippedDuplicate} duplicates`);
				if (result.skippedResurrection)
					parts.push(`${result.skippedResurrection} previously forgotten`);
				if (result.skippedProjectDenied)
					parts.push(`${result.skippedProjectDenied} project access denied`);
				if (result.skippedQuotaExceeded)
					parts.push(`${result.skippedQuotaExceeded} quota exceeded`);
				if (result.skippedValidation) parts.push(`${result.skippedValidation} validation errors`);
				if (parts.length) msg += ` Skipped: ${parts.join(', ')}.`;
			}
			toast.success(msg);
			showImportDialog = false;
		} catch {
			toast.error('Failed to import memories');
		} finally {
			isImporting = false;
		}
	}

	function categoryLabel(cat: string): string {
		return cat.replace(/_/g, ' ').replace(/\b\w/g, (c) => c.toUpperCase());
	}

	function sourceLabel(source: string): string {
		if (source === 'manual') return 'User-authored';
		if (source === 'user_corrected') return 'User-corrected';
		if (source === 'import') return 'Imported';
		return 'AI-extracted';
	}

	function originLabel(fact: MemoryFact): string {
		const origin = fact.originAuthor;
		if (origin === 'user') return 'User-authored';
		if (origin === 'assistant') return 'Inferred by assistant';
		if (origin === 'unknown' && fact.source === 'import') return 'Imported';
		return 'Unknown';
	}

	function handleScopeFilterChange(e: Event) {
		const value = (e.target as HTMLSelectElement).value as ScopeFilter;
		memoryStore.setScope(value);
		memoryStore.loadFacts(0);
	}

	function handleSourceTypeChange(e: Event) {
		const value = (e.target as HTMLSelectElement).value;
		memoryStore.setSourceType(value);
		memoryStore.loadFacts(0);
	}

	async function handleForgetByScope() {
		const scope = memoryStore.scopeFilter;
		if (scope === 'ALL') return;
		try {
			// GLOBAL scope → no projectId (deletes all global facts)
			// PROJECT scope → not currently actionable without specific project ID selection
			const count = await memoryStore.forgetByScope(scope === 'GLOBAL' ? undefined : undefined);
			toast.success(`Deleted ${count} facts in scope`);
		} catch {
			toast.error('Failed to delete facts by scope.');
		}
	}
</script>

<div class="memory-page">
	<div class="memory-header">
		<button
			type="button"
			class="back-btn"
			onclick={() => goto('/')}
			aria-label="Back to conversations"
		>
			<svg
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
				<line x1="19" y1="12" x2="5" y2="12" />
				<polyline points="12 19 5 12 12 5" />
			</svg>
		</button>
		<div class="memory-header-text">
			<h1 class="memory-title">Memory</h1>
			{#if memoryStore.stats}
				<span class="memory-count">
					{memoryStore.stats.totalFacts} / {memoryStore.stats.maxFacts} facts
				</span>
			{/if}
		</div>
		<div class="memory-header-actions">
			<Button variant="ghost" size="sm" onclick={handleExport} disabled={isExporting}>
				{isExporting ? 'Exporting...' : 'Export'}
			</Button>
			<Button variant="ghost" size="sm" onclick={openImportDialog}>Import</Button>
			<Button variant="primary" size="sm" onclick={openCreateForm}>Add fact</Button>
		</div>
	</div>

	{#if memoryStore.stats}
		<div class="memory-stats">
			<div class="memory-usage">
				<div class="memory-usage-bar">
					<div
						class="memory-usage-fill"
						class:memory-usage-warning={usagePercent > 80}
						class:memory-usage-critical={usagePercent > 95}
						style:width="{usagePercent}%"
					></div>
				</div>
				<span class="memory-usage-label">{usagePercent}% used</span>
			</div>
			<div class="memory-stats-row">
				{#if memoryStore.stats.recentlyAdded > 0}
					<span class="memory-stat-chip">
						+{memoryStore.stats.recentlyAdded} this week
					</span>
				{/if}
				{#if memoryStore.stats.recentlyAccessed > 0}
					<span class="memory-stat-chip">
						{memoryStore.stats.recentlyAccessed} accessed
					</span>
				{/if}
			</div>
			{#if Object.keys(memoryStore.stats.categoryCounts).length > 0}
				<div class="memory-category-tags">
					{#each Object.entries(memoryStore.stats.categoryCounts) as [cat, count] (cat)}
						<button
							type="button"
							class="category-tag"
							class:category-tag-active={memoryStore.categoryFilter === cat}
							onclick={() => {
								memoryStore.setCategory(memoryStore.categoryFilter === cat ? '' : cat);
								memoryStore.loadFacts(0);
							}}
						>
							{categoryLabel(cat)}
							<span class="category-tag-count">{count}</span>
						</button>
					{/each}
				</div>
			{/if}
		</div>
	{/if}

	<div class="memory-toolbar">
		<div class="memory-search">
			<svg
				class="memory-search-icon"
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
				type="text"
				class="memory-search-input"
				placeholder="Search facts..."
				bind:value={searchInput}
				oninput={handleSearch}
			/>
			{#if searchInput}
				<button
					type="button"
					class="memory-search-clear"
					onclick={() => {
						searchInput = '';
						memoryStore.setSearch('');
						memoryStore.loadFacts(0);
					}}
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
						<line x1="18" y1="6" x2="6" y2="18" />
						<line x1="6" y1="6" x2="18" y2="18" />
					</svg>
				</button>
			{/if}
		</div>

		<select
			class="memory-toolbar-select"
			value={memoryStore.categoryFilter}
			onchange={handleCategoryChange}
		>
			<option value="">All categories</option>
			{#each KNOWN_CATEGORIES as cat (cat)}
				<option value={cat}>{categoryLabel(cat)}</option>
			{/each}
		</select>

		<select
			class="memory-toolbar-select"
			value={memoryStore.scopeFilter}
			onchange={handleScopeFilterChange}
		>
			<option value="ALL">All scopes</option>
			<option value="GLOBAL">Global only</option>
			<option value="PROJECT">Project-scoped</option>
		</select>

		<select
			class="memory-toolbar-select"
			value={memoryStore.sourceTypeFilter}
			onchange={handleSourceTypeChange}
		>
			<option value="">All sources</option>
			<option value="ai">AI-extracted</option>
			<option value="manual">User-authored</option>
			<option value="user_corrected">User-corrected</option>
			<option value="import">Imported</option>
		</select>

		<select
			class="memory-toolbar-select"
			value={memoryStore.sortOption}
			onchange={handleSortChange}
		>
			<option value="createdAt,desc">Newest first</option>
			<option value="createdAt,asc">Oldest first</option>
			<option value="updatedAt,desc">Recently updated</option>
			<option value="content,asc">Alphabetical</option>
		</select>
	</div>

	{#if memoryStore.hasSelection}
		<div class="memory-selection-bar">
			<span class="memory-selection-count">{memoryStore.selectedIds.size} selected</span>
			<Button variant="ghost" size="sm" onclick={() => memoryStore.selectAll()}>Select all</Button>
			<Button variant="ghost" size="sm" onclick={() => memoryStore.clearSelection()}>Clear</Button>
			<Button variant="destructive" size="sm" onclick={handleBatchDelete}>Forget selected</Button>
		</div>
	{/if}

	{#if memoryStore.isLoading}
		<div class="memory-loading">
			<Spinner size="md" />
		</div>
	{:else if memoryStore.error}
		<div class="memory-empty">
			<p>{memoryStore.error}</p>
			<Button variant="secondary" size="sm" onclick={() => memoryStore.loadFacts()}>Retry</Button>
		</div>
	{:else if memoryStore.facts.length === 0}
		<div class="memory-empty">
			{#if memoryStore.searchQuery || memoryStore.categoryFilter}
				<p>No facts match your search</p>
				<Button
					variant="secondary"
					size="sm"
					onclick={() => {
						searchInput = '';
						memoryStore.setSearch('');
						memoryStore.setCategory('');
						memoryStore.loadFacts(0);
					}}
				>
					Clear filters
				</Button>
			{:else}
				<svg
					class="memory-empty-icon"
					width="40"
					height="40"
					viewBox="0 0 24 24"
					fill="none"
					stroke="currentColor"
					stroke-width="1.5"
					stroke-linecap="round"
					stroke-linejoin="round"
					aria-hidden="true"
				>
					<path d="M12 2a10 10 0 1 0 0 20 10 10 0 0 0 0-20z" />
					<path d="M12 16v-4" />
					<path d="M12 8h.01" />
				</svg>
				<p>No memory facts yet</p>
				<p class="memory-empty-hint">
					Facts are stored automatically during conversations, or you can add them manually.
				</p>
				<Button variant="primary" size="sm" onclick={openCreateForm}>Add your first fact</Button>
			{/if}
		</div>
	{:else}
		<div class="memory-list" role="list">
			{#each memoryStore.facts as fact (fact.id)}
				<div
					class="memory-card"
					class:memory-card-selected={memoryStore.selectedIds.has(fact.id)}
					role="listitem"
				>
					<div class="memory-card-select">
						<input
							type="checkbox"
							checked={memoryStore.selectedIds.has(fact.id)}
							onchange={() => memoryStore.toggleSelection(fact.id)}
							aria-label="Select fact"
						/>
					</div>
					<div class="memory-card-body">
						<p class="memory-card-content">{fact.content}</p>
						<div class="memory-card-meta">
							<span class="memory-card-category">{categoryLabel(fact.category)}</span>
							<span
								class="memory-card-source"
								class:source-ai={fact.source === 'ai'}
								class:source-manual={fact.source === 'manual'}
								class:source-edited={fact.source === 'user_corrected'}
								class:source-import={fact.source === 'import'}
							>
								{sourceLabel(fact.source)}
							</span>
							<span class="memory-card-origin" title="Origin: {originLabel(fact)}">
								{originLabel(fact)}
							</span>
							<time class="memory-card-date" datetime={fact.createdAt}>
								{formatTimestamp(fact.createdAt, displaySettingsStore.timestampFormat)}
							</time>
							{#if fact.projectId}
								<span class="memory-card-scope">project: {fact.projectId}</span>
							{:else}
								<span class="memory-card-scope">global</span>
							{/if}
							{#if fact.accessCount > 0}
								<span class="memory-card-usage" title="{fact.accessCount} times accessed">
									{fact.accessCount}x used
								</span>
							{/if}
						</div>
					</div>
					<div class="memory-card-actions">
						<button
							type="button"
							class="memory-card-action"
							onclick={() => openEditForm(fact)}
							aria-label="Edit fact"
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
								<path d="M11 4H4a2 2 0 0 0-2 2v14a2 2 0 0 0 2 2h14a2 2 0 0 0 2-2v-7" />
								<path d="M18.5 2.5a2.121 2.121 0 0 1 3 3L12 15l-4 1 1-4 9.5-9.5z" />
							</svg>
						</button>
						<button
							type="button"
							class="memory-card-action memory-card-action-danger"
							onclick={() => handleDeleteRequest(fact)}
							aria-label="Forget fact"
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
								<polyline points="3 6 5 6 21 6" />
								<path
									d="M19 6v14a2 2 0 0 1-2 2H7a2 2 0 0 1-2-2V6m3 0V4a2 2 0 0 1 2-2h4a2 2 0 0 1 2 2v2"
								/>
							</svg>
						</button>
					</div>
				</div>
			{/each}
		</div>

		{#if memoryStore.totalPages > 1}
			<div class="memory-pagination">
				<Button
					variant="ghost"
					size="sm"
					disabled={memoryStore.currentPage === 0}
					onclick={() => handlePageChange(memoryStore.currentPage - 1)}
				>
					Previous
				</Button>
				<span class="memory-pagination-info">
					Page {memoryStore.currentPage + 1} of {memoryStore.totalPages}
				</span>
				<Button
					variant="ghost"
					size="sm"
					disabled={memoryStore.currentPage >= memoryStore.totalPages - 1}
					onclick={() => handlePageChange(memoryStore.currentPage + 1)}
				>
					Next
				</Button>
			</div>
		{/if}
	{/if}
</div>

<!-- Create/Edit form dialog -->
{#if showForm}
	<div class="form-backdrop" onclick={closeForm} role="presentation"></div>
	<div class="form-dialog" role="dialog" aria-modal="true" aria-labelledby="form-title">
		<h2 id="form-title" class="form-title">
			{editingFact ? 'Edit fact' : 'Add fact'}
		</h2>
		<form
			onsubmit={(e) => {
				e.preventDefault();
				handleSubmit();
			}}
			class="form-body"
		>
			<div class="form-field">
				<label for="fact-content" class="form-label">Content</label>
				<textarea
					id="fact-content"
					class="form-textarea"
					rows="4"
					maxlength="2000"
					placeholder="What should the AI remember about you?"
					bind:value={formContent}
					disabled={saving}></textarea>
				<span class="form-char-count">{formContent.length} / 2000</span>
			</div>
			<div class="form-field">
				<label for="fact-category" class="form-label">Category</label>
				<select id="fact-category" class="form-select" bind:value={formCategory} disabled={saving}>
					<option value="">Auto-detect</option>
					{#each KNOWN_CATEGORIES as cat (cat)}
						<option value={cat}>{categoryLabel(cat)}</option>
					{/each}
				</select>
			</div>
			<div class="form-actions">
				<Button variant="secondary" size="sm" onclick={closeForm} disabled={saving}>Cancel</Button>
				<Button
					type="submit"
					variant="primary"
					size="sm"
					loading={saving}
					disabled={!formContent.trim()}
				>
					{editingFact ? 'Save changes' : 'Add fact'}
				</Button>
			</div>
		</form>
	</div>
{/if}

<!-- Import dialog -->
{#if showImportDialog}
	<div class="form-backdrop" onclick={() => (showImportDialog = false)} role="presentation"></div>
	<div
		class="form-dialog form-dialog-wide"
		role="dialog"
		aria-modal="true"
		aria-labelledby="import-title"
	>
		<h2 id="import-title" class="form-title">Import memories</h2>
		<div class="form-body">
			<div class="form-field">
				<label for="import-file" class="form-label">Select file</label>
				<input
					id="import-file"
					type="file"
					accept=".json"
					class="form-file-input"
					onchange={handleImportFileSelect}
				/>
			</div>
			{#if serverPreview}
				<div class="import-preview">
					<p class="import-preview-title">
						Server preview: {serverPreview.totalEntries} entries
					</p>
					<div class="import-preview-summary">
						<span class="import-stat import-stat-ok">{serverPreview.willImport} will import</span>
						{#if serverPreview.willSkipDuplicate}
							<span class="import-stat import-stat-skip"
								>{serverPreview.willSkipDuplicate} duplicates</span
							>
						{/if}
						{#if serverPreview.willSkipResurrection}
							<span class="import-stat import-stat-warn"
								>{serverPreview.willSkipResurrection} previously forgotten</span
							>
						{/if}
						{#if serverPreview.willSkipProjectDenied}
							<span class="import-stat import-stat-skip"
								>{serverPreview.willSkipProjectDenied} project denied</span
							>
						{/if}
						{#if serverPreview.willSkipQuotaExceeded}
							<span class="import-stat import-stat-skip"
								>{serverPreview.willSkipQuotaExceeded} quota exceeded</span
							>
						{/if}
						{#if serverPreview.willSkipValidation}
							<span class="import-stat import-stat-skip"
								>{serverPreview.willSkipValidation} validation errors</span
							>
						{/if}
					</div>
					{#if serverPreview.willSkipResurrection > 0}
						<label class="import-resurrection-opt-in">
							<input type="checkbox" bind:checked={allowResurrection} />
							Re-import {serverPreview.willSkipResurrection} previously forgotten facts as new entries
						</label>
					{/if}
					<div class="import-preview-list">
						{#each serverPreview.entries.slice(0, 10) as entry, i (i)}
							<div class="import-preview-item">
								<span class="import-preview-content"
									>{entry.content?.slice(0, 80)}{(entry.content?.length ?? 0) > 80
										? '...'
										: ''}</span
								>
								<span class="import-preview-category">{categoryLabel(entry.category)}</span>
								<span
									class="import-preview-outcome"
									class:outcome-ok={entry.predictedOutcome === 'WILL_IMPORT'}
									class:outcome-warn={entry.predictedOutcome === 'RESURRECTION_WARNING'}
									class:outcome-skip={entry.predictedOutcome !== 'WILL_IMPORT' &&
										entry.predictedOutcome !== 'RESURRECTION_WARNING'}
								>
									{entry.predictedOutcome.replace(/_/g, ' ').toLowerCase()}
								</span>
							</div>
						{/each}
					</div>
				</div>
			{:else if isImporting}
				<div class="import-preview">
					<p class="import-preview-title">Loading server preview…</p>
				</div>
			{/if}
			<div class="form-actions">
				<Button variant="secondary" size="sm" onclick={() => (showImportDialog = false)}>
					Cancel
				</Button>
				<Button
					variant="primary"
					size="sm"
					loading={isImporting}
					disabled={!serverPreview?.previewToken}
					onclick={handleImport}
				>
					Confirm import
				</Button>
			</div>
		</div>
	</div>
{/if}

<ConfirmDialog
	open={deleteTarget !== null}
	title="Forget this fact"
	message="This fact will be removed from your memory. The AI will no longer reference it."
	confirmLabel="Forget"
	variant="destructive"
	onconfirm={confirmDelete}
	oncancel={cancelDelete}
/>

<ConfirmDialog
	open={showBatchDeleteConfirm}
	title="Forget selected facts"
	message="The selected facts will be removed from your memory. This action cannot be undone."
	confirmLabel="Forget all"
	variant="destructive"
	onconfirm={confirmBatchDelete}
	oncancel={cancelBatchDelete}
/>

<style>
	.memory-page {
		display: flex;
		flex-direction: column;
		height: 100%;
		overflow-y: auto;
		padding: var(--space-4);
		max-width: 720px;
		margin: 0 auto;
		width: 100%;
		gap: var(--space-4);
	}

	.memory-header {
		display: flex;
		align-items: center;
		gap: var(--space-3);
		padding-top: var(--space-2);
	}

	.back-btn {
		display: flex;
		align-items: center;
		justify-content: center;
		width: var(--space-8);
		height: var(--space-8);
		border: 1px solid var(--color-border-subtle);
		border-radius: var(--radius-md);
		background: var(--color-surface-elevated);
		color: var(--color-text-secondary);
		cursor: pointer;
		flex-shrink: 0;
		transition:
			color var(--duration-fast) var(--ease-out),
			background-color var(--duration-fast) var(--ease-out);
	}

	.back-btn:hover {
		color: var(--color-text-primary);
		background: var(--color-state-hover-bg);
	}

	.back-btn:focus-visible {
		outline: 2px solid var(--color-border-focus);
		outline-offset: 2px;
	}

	.memory-header-text {
		display: flex;
		align-items: baseline;
		gap: var(--space-3);
		flex: 1;
		min-width: 0;
	}

	.memory-title {
		font-size: var(--font-size-lg);
		font-weight: var(--font-weight-semibold);
		color: var(--color-text-primary);
		margin: 0;
	}

	.memory-count {
		font-size: var(--font-size-xs);
		color: var(--color-text-tertiary);
		white-space: nowrap;
	}

	.memory-header-actions {
		display: flex;
		gap: var(--space-1_5);
		flex-shrink: 0;
	}

	/* Stats */
	.memory-stats {
		display: flex;
		flex-direction: column;
		gap: var(--space-3);
		padding: var(--space-3) var(--space-4);
		background: var(--color-surface);
		border: 1px solid var(--color-border-subtle);
		border-radius: var(--radius-lg);
	}

	.memory-usage {
		display: flex;
		align-items: center;
		gap: var(--space-3);
	}

	.memory-usage-bar {
		flex: 1;
		height: 6px;
		background: var(--color-border-subtle);
		border-radius: var(--radius-full);
		overflow: hidden;
	}

	.memory-usage-fill {
		height: 100%;
		background: var(--color-accent-base);
		border-radius: var(--radius-full);
		transition: width var(--duration-normal) var(--ease-out);
	}

	.memory-usage-warning {
		background: var(--color-feedback-warning-fg);
	}

	.memory-usage-critical {
		background: var(--color-feedback-error-fg);
	}

	.memory-usage-label {
		font-size: var(--font-size-xs);
		color: var(--color-text-tertiary);
		white-space: nowrap;
		min-width: 60px;
		text-align: right;
	}

	.memory-stats-row {
		display: flex;
		gap: var(--space-2);
	}

	.memory-stat-chip {
		font-size: var(--font-size-xs);
		color: var(--color-text-secondary);
		background: var(--color-surface-elevated);
		padding: var(--space-0_5) var(--space-2);
		border-radius: var(--radius-full);
		border: 1px solid var(--color-border-subtle);
	}

	.memory-category-tags {
		display: flex;
		flex-wrap: wrap;
		gap: var(--space-1_5);
	}

	.category-tag {
		display: inline-flex;
		align-items: center;
		gap: var(--space-1);
		padding: var(--space-0_5) var(--space-2);
		font-size: var(--font-size-xs);
		color: var(--color-text-secondary);
		background: var(--color-surface-elevated);
		border: 1px solid var(--color-border-subtle);
		border-radius: var(--radius-full);
		cursor: pointer;
		transition:
			border-color var(--duration-fast) var(--ease-out),
			color var(--duration-fast) var(--ease-out),
			background-color var(--duration-fast) var(--ease-out);
	}

	.category-tag:hover {
		border-color: var(--color-border-default);
		color: var(--color-text-primary);
	}

	.category-tag-active {
		background: var(--color-accent-subtle-bg);
		border-color: var(--color-accent-base);
		color: var(--color-accent-emphasis);
	}

	.category-tag-count {
		font-size: var(--font-size-xs);
		color: var(--color-text-disabled);
	}

	.category-tag-active .category-tag-count {
		color: var(--color-accent-base);
	}

	/* Toolbar */
	.memory-toolbar {
		display: flex;
		gap: var(--space-2);
		flex-wrap: wrap;
	}

	.memory-search {
		flex: 1;
		min-width: 180px;
		display: flex;
		align-items: center;
		gap: var(--space-2);
		padding: 0 var(--space-3);
		height: var(--space-10);
		background: var(--color-surface);
		border: 1px solid var(--color-border-default);
		border-radius: var(--radius-md);
		transition:
			border-color var(--duration-fast) var(--ease-out),
			box-shadow var(--duration-fast) var(--ease-out);
	}

	.memory-search:focus-within {
		border-color: var(--color-border-focus);
		box-shadow: 0 0 0 1px var(--color-border-focus);
	}

	.memory-search-icon {
		color: var(--color-text-tertiary);
		flex-shrink: 0;
	}

	.memory-search-input {
		flex: 1;
		background: none;
		border: none;
		outline: none;
		font-size: var(--font-size-sm);
		color: var(--color-text-primary);
	}

	.memory-search-input::placeholder {
		color: var(--color-text-tertiary);
	}

	.memory-search-clear {
		display: flex;
		align-items: center;
		justify-content: center;
		width: var(--space-6);
		height: var(--space-6);
		background: none;
		border: none;
		border-radius: var(--radius-sm);
		color: var(--color-text-tertiary);
		cursor: pointer;
		flex-shrink: 0;
	}

	.memory-search-clear:hover {
		color: var(--color-text-secondary);
	}

	.memory-toolbar-select {
		height: var(--space-10);
		padding: 0 var(--space-3);
		background: var(--color-surface);
		border: 1px solid var(--color-border-default);
		border-radius: var(--radius-md);
		font-size: var(--font-size-sm);
		color: var(--color-text-primary);
		cursor: pointer;
	}

	/* Selection bar */
	.memory-selection-bar {
		display: flex;
		align-items: center;
		gap: var(--space-2);
		padding: var(--space-2) var(--space-3);
		background: var(--color-accent-subtle-bg);
		border: 1px solid var(--color-accent-base);
		border-radius: var(--radius-md);
		flex-wrap: wrap;
	}

	.memory-selection-count {
		font-size: var(--font-size-sm);
		color: var(--color-accent-emphasis);
		font-weight: var(--font-weight-medium);
		margin-right: auto;
	}

	/* Loading / Empty */
	.memory-loading {
		display: flex;
		justify-content: center;
		padding: var(--space-12) 0;
	}

	.memory-empty {
		display: flex;
		flex-direction: column;
		align-items: center;
		gap: var(--space-3);
		padding: var(--space-12) var(--space-4);
		text-align: center;
	}

	.memory-empty p {
		font-size: var(--font-size-sm);
		color: var(--color-text-tertiary);
		margin: 0;
	}

	.memory-empty-icon {
		color: var(--color-text-disabled);
	}

	.memory-empty-hint {
		max-width: 320px;
		line-height: var(--leading-relaxed);
	}

	/* List */
	.memory-list {
		display: flex;
		flex-direction: column;
		gap: var(--space-2);
	}

	.memory-card {
		display: flex;
		gap: var(--space-3);
		padding: var(--space-3) var(--space-4);
		background: var(--color-surface);
		border: 1px solid var(--color-border-subtle);
		border-radius: var(--radius-md);
		transition:
			border-color var(--duration-fast) var(--ease-out),
			background-color var(--duration-fast) var(--ease-out);
	}

	.memory-card:hover {
		border-color: var(--color-border-default);
	}

	.memory-card-selected {
		border-color: var(--color-accent-base);
		background: var(--color-accent-subtle-bg);
	}

	.memory-card-select {
		display: flex;
		align-items: flex-start;
		padding-top: var(--space-0_5);
		flex-shrink: 0;
	}

	.memory-card-select input[type='checkbox'] {
		width: 16px;
		height: 16px;
		cursor: pointer;
		accent-color: var(--color-accent-base);
	}

	.memory-card-body {
		flex: 1;
		min-width: 0;
		display: flex;
		flex-direction: column;
		gap: var(--space-1_5);
	}

	.memory-card-content {
		font-size: var(--font-size-sm);
		color: var(--color-text-primary);
		line-height: var(--leading-relaxed);
		margin: 0;
		word-break: break-word;
	}

	.memory-card-meta {
		display: flex;
		align-items: center;
		gap: var(--space-2);
		flex-wrap: wrap;
	}

	.memory-card-category {
		font-size: var(--font-size-xs);
		color: var(--color-accent-emphasis);
		background: var(--color-accent-subtle-bg);
		padding: var(--space-0_5) var(--space-2);
		border-radius: var(--radius-full);
	}

	.memory-card-source {
		font-size: var(--font-size-xs);
		padding: var(--space-0_5) var(--space-1_5);
		border-radius: var(--radius-sm);
	}

	.source-ai {
		color: var(--color-text-tertiary);
		background: var(--color-surface-elevated);
	}

	.source-manual {
		color: var(--color-accent-emphasis);
		background: var(--color-accent-subtle-bg);
	}

	.source-edited {
		color: var(--color-feedback-warning-fg);
		background: color-mix(in srgb, var(--color-feedback-warning-fg) 10%, transparent);
	}

	.memory-card-date {
		font-size: var(--font-size-xs);
		color: var(--color-text-tertiary);
	}

	.memory-card-scope {
		font-size: var(--font-size-xs);
		color: var(--color-text-tertiary);
		background: var(--color-surface-elevated);
		padding: var(--space-0_5) var(--space-1_5);
		border-radius: var(--radius-sm);
		border: 1px solid var(--color-border-subtle);
	}

	.memory-card-usage {
		font-size: var(--font-size-xs);
		color: var(--color-text-tertiary);
	}

	.memory-card-actions {
		display: flex;
		flex-direction: column;
		gap: var(--space-1);
		flex-shrink: 0;
		opacity: 0;
		transition: opacity var(--duration-fast) var(--ease-out);
	}

	.memory-card:hover .memory-card-actions {
		opacity: 1;
	}

	.memory-card-action {
		display: flex;
		align-items: center;
		justify-content: center;
		width: var(--space-7);
		height: var(--space-7);
		border: none;
		background: none;
		border-radius: var(--radius-sm);
		color: var(--color-text-tertiary);
		cursor: pointer;
		transition:
			color var(--duration-fast) var(--ease-out),
			background-color var(--duration-fast) var(--ease-out);
	}

	.memory-card-action:hover {
		color: var(--color-text-primary);
		background: var(--color-state-hover-bg);
	}

	.memory-card-action-danger:hover {
		color: var(--color-feedback-error-fg);
	}

	.memory-card-action:focus-visible {
		outline: 2px solid var(--color-border-focus);
		outline-offset: 1px;
	}

	/* Pagination */
	.memory-pagination {
		display: flex;
		align-items: center;
		justify-content: center;
		gap: var(--space-3);
		padding: var(--space-3) 0;
	}

	.memory-pagination-info {
		font-size: var(--font-size-sm);
		color: var(--color-text-tertiary);
	}

	/* Form dialog */
	.form-backdrop {
		position: fixed;
		inset: 0;
		background-color: var(--color-overlay);
		z-index: var(--z-modal);
		backdrop-filter: blur(var(--blur-sm));
	}

	.form-dialog {
		position: fixed;
		top: 50%;
		left: 50%;
		transform: translate(-50%, -50%);
		width: calc(100% - var(--space-8));
		max-width: 480px;
		background: var(--color-surface-elevated);
		border-radius: var(--radius-lg);
		box-shadow: var(--shadow-lg);
		padding: var(--space-5);
		z-index: calc(var(--z-modal) + 1);
		display: flex;
		flex-direction: column;
		gap: var(--space-4);
	}

	.form-dialog-wide {
		max-width: 560px;
	}

	.form-title {
		font-size: var(--font-size-base);
		font-weight: var(--font-weight-semibold);
		color: var(--color-text-primary);
		margin: 0;
	}

	.form-body {
		display: flex;
		flex-direction: column;
		gap: var(--space-4);
	}

	.form-field {
		display: flex;
		flex-direction: column;
		gap: var(--space-1);
	}

	.form-label {
		font-size: var(--font-size-sm);
		font-weight: var(--font-weight-medium);
		color: var(--color-text-secondary);
	}

	.form-textarea {
		width: 100%;
		padding: var(--space-2_5) var(--space-3);
		border: 1px solid var(--color-border-default);
		border-radius: var(--radius-md);
		background: var(--color-surface);
		font-size: var(--font-size-sm);
		color: var(--color-text-primary);
		resize: vertical;
		min-height: 100px;
		line-height: var(--leading-relaxed);
		font-family: inherit;
	}

	.form-textarea:focus {
		outline: none;
		border-color: var(--color-border-focus);
		box-shadow: 0 0 0 1px var(--color-border-focus);
	}

	.form-textarea::placeholder {
		color: var(--color-text-tertiary);
	}

	.form-char-count {
		font-size: var(--font-size-xs);
		color: var(--color-text-disabled);
		text-align: right;
	}

	.form-select {
		height: var(--space-10);
		padding: 0 var(--space-3);
		background: var(--color-surface);
		border: 1px solid var(--color-border-default);
		border-radius: var(--radius-md);
		font-size: var(--font-size-sm);
		color: var(--color-text-primary);
	}

	.form-select:focus {
		outline: none;
		border-color: var(--color-border-focus);
		box-shadow: 0 0 0 1px var(--color-border-focus);
	}

	.form-file-input {
		font-size: var(--font-size-sm);
		color: var(--color-text-primary);
	}

	.form-actions {
		display: flex;
		justify-content: flex-end;
		gap: var(--space-2);
	}

	/* Import preview */
	.import-preview {
		display: flex;
		flex-direction: column;
		gap: var(--space-2);
	}

	.import-preview-title {
		font-size: var(--font-size-sm);
		font-weight: var(--font-weight-medium);
		color: var(--color-text-secondary);
		margin: 0;
	}

	.import-preview-list {
		display: flex;
		flex-direction: column;
		gap: var(--space-1);
		max-height: 200px;
		overflow-y: auto;
		border: 1px solid var(--color-border-subtle);
		border-radius: var(--radius-md);
		padding: var(--space-2);
	}

	.import-preview-item {
		display: flex;
		align-items: center;
		justify-content: space-between;
		gap: var(--space-2);
		padding: var(--space-1) 0;
	}

	.import-preview-item:not(:last-child) {
		border-bottom: 1px solid var(--color-border-subtle);
	}

	.import-preview-content {
		font-size: var(--font-size-xs);
		color: var(--color-text-primary);
		flex: 1;
		min-width: 0;
		overflow: hidden;
		text-overflow: ellipsis;
		white-space: nowrap;
	}

	.import-preview-category {
		font-size: var(--font-size-xs);
		color: var(--color-text-tertiary);
		flex-shrink: 0;
	}

	.import-preview-summary {
		display: flex;
		flex-wrap: wrap;
		gap: var(--space-2);
	}

	.import-stat {
		font-size: var(--font-size-xs);
		padding: var(--space-0-5) var(--space-1-5);
		border-radius: var(--radius-full);
	}

	.import-stat-ok {
		background: var(--color-success-subtle);
		color: var(--color-success);
	}

	.import-stat-skip {
		background: var(--color-bg-tertiary);
		color: var(--color-text-tertiary);
	}

	.import-stat-warn {
		background: var(--color-warning-subtle);
		color: var(--color-warning);
	}

	.import-resurrection-opt-in {
		display: flex;
		align-items: center;
		gap: var(--space-2);
		font-size: var(--font-size-sm);
		color: var(--color-text-secondary);
		cursor: pointer;
	}

	.import-preview-outcome {
		font-size: var(--font-size-xs);
		flex-shrink: 0;
	}

	.outcome-ok {
		color: var(--color-success);
	}

	.outcome-warn {
		color: var(--color-warning);
	}

	.outcome-skip {
		color: var(--color-text-tertiary);
	}

	.memory-card-origin {
		font-size: var(--font-size-xs);
		color: var(--color-text-tertiary);
	}

	.source-import {
		background: var(--color-bg-tertiary);
		color: var(--color-text-tertiary);
	}

	@media (prefers-reduced-motion: reduce) {
		.back-btn,
		.memory-card,
		.memory-card-actions,
		.memory-card-action,
		.memory-search,
		.category-tag,
		.memory-usage-fill {
			transition: none;
		}

		.memory-card-actions {
			opacity: 1;
		}
	}
</style>
