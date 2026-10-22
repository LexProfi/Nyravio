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
	import type { MemoryFact, SortOption, MemoryExportEntry } from '#lib/memory/types.ts';
	import { formatTimestamp } from '#lib/utils/time.ts';
	import { displaySettingsStore } from '#lib/stores/displaySettings.svelte.ts';
	import Spinner from '#lib/components/Spinner.svelte';
	import Button from '#lib/components/Button.svelte';
	import ConfirmDialog from '#lib/components/ConfirmDialog.svelte';

	let showForm = $state(false);
	let editingFact: MemoryFact | null = $state(null);
	let formContent = $state('');
	let formCategory = $state('');
	let formTags = $state('');
	let saving = $state(false);
	let deleteTarget: MemoryFact | null = $state(null);
	let showBatchDeleteConfirm = $state(false);
	let searchInput = $state('');
	let searchTimeout: ReturnType<typeof setTimeout> | undefined;

	// Tag input for individual facts
	let tagInputFactId: string | null = $state(null);
	let tagInputValue = $state('');

	// Bulk tag dialog
	let showBulkTagDialog = $state(false);
	let bulkTagAction: 'add' | 'remove' = $state('add');
	let bulkTagValue = $state('');

	// Import/export
	let showImportDialog = $state(false);
	let importFile: File | null = $state(null);
	let importPreview: MemoryExportEntry[] | null = $state(null);
	let importStrategy: 'skip' | 'overwrite' | 'merge' = $state('skip');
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
		memoryStore.loadTags();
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
		formTags = '';
		showForm = true;
	}

	function openEditForm(fact: MemoryFact) {
		editingFact = fact;
		formContent = fact.content;
		formCategory = fact.category;
		formTags = fact.tags.join(', ');
		showForm = true;
	}

	function closeForm() {
		showForm = false;
		editingFact = null;
		formContent = '';
		formCategory = '';
		formTags = '';
	}

	function parseTags(input: string): string[] {
		return input
			.split(',')
			.map((t) => t.trim().toLowerCase())
			.filter((t) => t.length > 0);
	}

	async function handleSubmit() {
		if (!formContent.trim() || saving) return;
		saving = true;
		const tags = parseTags(formTags);
		try {
			if (editingFact) {
				await memoryStore.updateFact(editingFact.id, {
					content: formContent.trim(),
					category: formCategory || undefined,
					tags
				});
				toast.success('Fact updated');
			} else {
				await memoryStore.createFact({
					content: formContent.trim(),
					category: formCategory || undefined,
					tags
				});
				toast.success('Fact created');
			}
			closeForm();
		} catch {
			toast.error(editingFact ? 'Failed to update fact' : 'Failed to create fact');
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
			await memoryStore.deleteFact(deleteTarget.id);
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
			const count = await memoryStore.batchDelete();
			toast.success(`${count} fact${count === 1 ? '' : 's'} forgotten`);
		} catch {
			toast.error('Failed to forget selected facts');
		}
		showBatchDeleteConfirm = false;
	}

	function cancelBatchDelete() {
		showBatchDeleteConfirm = false;
	}

	// Tag operations
	function openTagInput(factId: string) {
		tagInputFactId = factId;
		tagInputValue = '';
	}

	async function submitTag() {
		if (!tagInputFactId || !tagInputValue.trim()) return;
		try {
			await memoryStore.addTag(tagInputFactId, tagInputValue.trim());
			tagInputValue = '';
			tagInputFactId = null;
		} catch {
			toast.error('Failed to add tag');
		}
	}

	async function handleRemoveTag(factId: string, tag: string) {
		try {
			await memoryStore.removeTag(factId, tag);
		} catch {
			toast.error('Failed to remove tag');
		}
	}

	function openBulkTagDialog(action: 'add' | 'remove') {
		bulkTagAction = action;
		bulkTagValue = '';
		showBulkTagDialog = true;
	}

	async function handleBulkTag() {
		if (!bulkTagValue.trim()) return;
		try {
			const count =
				bulkTagAction === 'add'
					? await memoryStore.bulkAddTag(bulkTagValue.trim())
					: await memoryStore.bulkRemoveTag(bulkTagValue.trim());
			toast.success(`Tag ${bulkTagAction === 'add' ? 'added to' : 'removed from'} ${count} facts`);
		} catch {
			toast.error(`Failed to ${bulkTagAction} tag`);
		}
		showBulkTagDialog = false;
	}

	// Import/export
	async function handleExport() {
		isExporting = true;
		try {
			const data = await memoryStore.exportMemories();
			const blob = new Blob([JSON.stringify(data, null, 2)], { type: 'application/json' });
			const url = URL.createObjectURL(blob);
			const a = document.createElement('a');
			a.href = url;
			a.download = `nyravio-memories-${new Date().toISOString().slice(0, 10)}.json`;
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
		importPreview = null;
		importStrategy = 'skip';
		showImportDialog = true;
	}

	async function handleImportFileSelect(e: Event) {
		const input = e.target as HTMLInputElement;
		const file = input.files?.[0];
		if (!file) return;
		importFile = file;
		try {
			const text = await file.text();
			const data = JSON.parse(text);
			if (data.facts && Array.isArray(data.facts)) {
				importPreview = data.facts.slice(0, 10);
			}
		} catch {
			toast.error('Invalid file format');
			importFile = null;
		}
	}

	async function handleImport() {
		if (!importFile) return;
		isImporting = true;
		try {
			const text = await importFile.text();
			const data = JSON.parse(text);
			const result = await memoryStore.importMemories({
				version: data.version ?? 1,
				tenantId: data.tenantId,
				conflictStrategy: importStrategy,
				facts: data.facts
			});
			toast.success(result.message);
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
		if (source === 'manual') return 'Manual';
		if (source === 'user_corrected') return 'Edited';
		return 'AI';
	}

	function tagColor(tag: string): string {
		let hash = 0;
		for (let i = 0; i < tag.length; i++) {
			hash = tag.charCodeAt(i) + ((hash << 5) - hash);
		}
		const hues = [210, 150, 340, 30, 270, 180, 50, 300, 120, 0, 240, 80];
		return `hsl(${hues[Math.abs(hash) % hues.length]}, 55%, 50%)`;
	}

	// Timeline helpers
	function timelineGroups(factList: MemoryFact[]): { label: string; facts: MemoryFact[] }[] {
		const groupIndex: Record<string, MemoryFact[]> = {};
		const keys: string[] = [];
		for (const fact of factList) {
			const date = new Date(fact.createdAt);
			const key = `${date.getFullYear()}-${String(date.getMonth() + 1).padStart(2, '0')}`;
			if (!groupIndex[key]) {
				groupIndex[key] = [];
				keys.push(key);
			}
			groupIndex[key].push(fact);
		}
		return keys
			.sort((a, b) => b.localeCompare(a))
			.map((key) => ({
				label: new Date(groupIndex[key][0].createdAt).toLocaleDateString(undefined, {
					year: 'numeric',
					month: 'long'
				}),
				facts: groupIndex[key]
			}));
	}

	const timeline = $derived(timelineGroups(memoryStore.facts));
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
			{#if memoryStore.stats.topTags.length > 0}
				<div class="memory-tag-summary">
					{#each memoryStore.stats.topTags as tagItem (tagItem.tag)}
						<button
							type="button"
							class="tag-chip"
							class:tag-chip-active={memoryStore.tagFilter === tagItem.tag}
							style:--tag-color={tagColor(tagItem.tag)}
							onclick={() => {
								memoryStore.setTagFilter(memoryStore.tagFilter === tagItem.tag ? '' : tagItem.tag);
								memoryStore.loadFacts(0);
							}}
						>
							{tagItem.tag}
							<span class="tag-chip-count">{tagItem.count}</span>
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
			value={memoryStore.sortOption}
			onchange={handleSortChange}
		>
			<option value="createdAt,desc">Newest first</option>
			<option value="createdAt,asc">Oldest first</option>
			<option value="updatedAt,desc">Recently updated</option>
			<option value="content,asc">Alphabetical</option>
		</select>

		<div class="memory-view-toggle" role="group" aria-label="View mode">
			<button
				type="button"
				class="view-toggle-btn"
				class:view-toggle-active={memoryStore.viewMode === 'list'}
				onclick={() => memoryStore.setViewMode('list')}
				aria-label="List view"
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
					<line x1="8" y1="6" x2="21" y2="6" />
					<line x1="8" y1="12" x2="21" y2="12" />
					<line x1="8" y1="18" x2="21" y2="18" />
					<line x1="3" y1="6" x2="3.01" y2="6" />
					<line x1="3" y1="12" x2="3.01" y2="12" />
					<line x1="3" y1="18" x2="3.01" y2="18" />
				</svg>
			</button>
			<button
				type="button"
				class="view-toggle-btn"
				class:view-toggle-active={memoryStore.viewMode === 'timeline'}
				onclick={() => memoryStore.setViewMode('timeline')}
				aria-label="Timeline view"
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
					<circle cx="12" cy="12" r="10" />
					<polyline points="12 6 12 12 16 14" />
				</svg>
			</button>
		</div>
	</div>

	{#if memoryStore.hasSelection}
		<div class="memory-selection-bar">
			<span class="memory-selection-count">{memoryStore.selectedIds.size} selected</span>
			<Button variant="ghost" size="sm" onclick={() => memoryStore.selectAll()}>Select all</Button>
			<Button variant="ghost" size="sm" onclick={() => memoryStore.clearSelection()}>Clear</Button>
			<Button variant="ghost" size="sm" onclick={() => openBulkTagDialog('add')}>Add tag</Button>
			<Button variant="ghost" size="sm" onclick={() => openBulkTagDialog('remove')}
				>Remove tag</Button
			>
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
			{#if memoryStore.searchQuery || memoryStore.categoryFilter || memoryStore.tagFilter}
				<p>No facts match your search</p>
				<Button
					variant="secondary"
					size="sm"
					onclick={() => {
						searchInput = '';
						memoryStore.setSearch('');
						memoryStore.setCategory('');
						memoryStore.setTagFilter('');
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
	{:else if memoryStore.viewMode === 'timeline'}
		<!-- Timeline view -->
		<div class="memory-timeline">
			{#each timeline as group (group.label)}
				<div class="timeline-group">
					<div class="timeline-group-header">
						<div class="timeline-dot"></div>
						<h3 class="timeline-group-label">{group.label}</h3>
						<span class="timeline-group-count">{group.facts.length}</span>
					</div>
					<div class="timeline-group-facts">
						{#each group.facts as fact (fact.id)}
							<div class="timeline-card">
								<div class="timeline-card-header">
									<span
										class="timeline-card-source"
										class:source-ai={fact.source === 'ai'}
										class:source-manual={fact.source === 'manual'}
										class:source-edited={fact.source === 'user_corrected'}
									>
										{sourceLabel(fact.source)}
									</span>
									<time class="timeline-card-date" datetime={fact.createdAt}>
										{formatTimestamp(fact.createdAt, displaySettingsStore.timestampFormat)}
									</time>
									{#if fact.accessCount > 0}
										<span class="timeline-card-usage" title="{fact.accessCount} times accessed">
											{fact.accessCount}x
										</span>
									{/if}
								</div>
								<p class="timeline-card-content">{fact.content}</p>
								<div class="timeline-card-meta">
									<span class="memory-card-category">{categoryLabel(fact.category)}</span>
									{#each fact.tags as tag (tag)}
										<span class="tag-chip-sm" style:--tag-color={tagColor(tag)}>{tag}</span>
									{/each}
								</div>
							</div>
						{/each}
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
	{:else}
		<!-- List view -->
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
							>
								{sourceLabel(fact.source)}
							</span>
							<time class="memory-card-date" datetime={fact.createdAt}>
								{formatTimestamp(fact.createdAt, displaySettingsStore.timestampFormat)}
							</time>
							{#if fact.projectId}
								<span class="memory-card-scope">project</span>
							{/if}
							{#if fact.accessCount > 0}
								<span class="memory-card-usage" title="{fact.accessCount} times accessed">
									{fact.accessCount}x used
								</span>
							{/if}
						</div>
						{#if fact.tags.length > 0 || tagInputFactId === fact.id}
							<div class="memory-card-tags">
								{#each fact.tags as tag (tag)}
									<span class="tag-chip-sm" style:--tag-color={tagColor(tag)}>
										{tag}
										<button
											type="button"
											class="tag-remove"
											onclick={() => handleRemoveTag(fact.id, tag)}
											aria-label="Remove tag {tag}">&times;</button
										>
									</span>
								{/each}
								{#if tagInputFactId === fact.id}
									<input
										type="text"
										class="tag-inline-input"
										placeholder="tag name"
										bind:value={tagInputValue}
										onkeydown={(e) => {
											if (e.key === 'Enter') {
												e.preventDefault();
												submitTag();
											}
											if (e.key === 'Escape') {
												tagInputFactId = null;
											}
										}}
									/>
								{/if}
								{#if tagInputFactId !== fact.id && fact.tags.length < 10}
									<button
										type="button"
										class="tag-add-btn"
										onclick={() => openTagInput(fact.id)}
										aria-label="Add tag">+</button
									>
								{/if}
							</div>
						{:else}
							<div class="memory-card-tags">
								<button
									type="button"
									class="tag-add-btn"
									onclick={() => openTagInput(fact.id)}
									aria-label="Add tag">+ tag</button
								>
							</div>
						{/if}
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
			<div class="form-field">
				<label for="fact-tags" class="form-label">Tags</label>
				<input
					id="fact-tags"
					type="text"
					class="form-input"
					placeholder="tag1, tag2, tag3"
					bind:value={formTags}
					disabled={saving}
				/>
				<span class="form-hint">Comma-separated, max 10 tags</span>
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

<!-- Bulk tag dialog -->
{#if showBulkTagDialog}
	<div class="form-backdrop" onclick={() => (showBulkTagDialog = false)} role="presentation"></div>
	<div class="form-dialog" role="dialog" aria-modal="true" aria-labelledby="bulk-tag-title">
		<h2 id="bulk-tag-title" class="form-title">
			{bulkTagAction === 'add' ? 'Add tag to selected' : 'Remove tag from selected'}
		</h2>
		<form
			onsubmit={(e) => {
				e.preventDefault();
				handleBulkTag();
			}}
			class="form-body"
		>
			<div class="form-field">
				<label for="bulk-tag-input" class="form-label">Tag</label>
				<input
					id="bulk-tag-input"
					type="text"
					class="form-input"
					placeholder="Enter tag name"
					bind:value={bulkTagValue}
				/>
			</div>
			<div class="form-actions">
				<Button variant="secondary" size="sm" onclick={() => (showBulkTagDialog = false)}>
					Cancel
				</Button>
				<Button type="submit" variant="primary" size="sm" disabled={!bulkTagValue.trim()}>
					{bulkTagAction === 'add' ? 'Add tag' : 'Remove tag'}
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
			{#if importPreview}
				<div class="import-preview">
					<p class="import-preview-title">
						Preview ({importPreview.length} of {importFile ? '...' : '0'} facts)
					</p>
					<div class="import-preview-list">
						{#each importPreview as entry, i (i)}
							<div class="import-preview-item">
								<span class="import-preview-content"
									>{entry.content.slice(0, 80)}{entry.content.length > 80 ? '...' : ''}</span
								>
								<span class="import-preview-category">{categoryLabel(entry.category)}</span>
							</div>
						{/each}
					</div>
				</div>
				<div class="form-field">
					<label for="import-strategy" class="form-label">Conflict resolution</label>
					<select id="import-strategy" class="form-select" bind:value={importStrategy}>
						<option value="skip">Skip duplicates (default)</option>
						<option value="overwrite">Overwrite existing</option>
						<option value="merge">Merge</option>
					</select>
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
					disabled={!importFile || !importPreview}
					onclick={handleImport}
				>
					Import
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
		color: var(--color-accent-text);
	}

	.category-tag-count {
		font-size: var(--font-size-xs);
		color: var(--color-text-disabled);
	}

	.category-tag-active .category-tag-count {
		color: var(--color-accent-base);
	}

	.memory-tag-summary {
		display: flex;
		flex-wrap: wrap;
		gap: var(--space-1_5);
	}

	.tag-chip {
		display: inline-flex;
		align-items: center;
		gap: var(--space-1);
		padding: var(--space-0_5) var(--space-2);
		font-size: var(--font-size-xs);
		color: var(--tag-color, var(--color-text-secondary));
		background: color-mix(in srgb, var(--tag-color, var(--color-text-secondary)) 10%, transparent);
		border: 1px solid
			color-mix(in srgb, var(--tag-color, var(--color-border-subtle)) 30%, transparent);
		border-radius: var(--radius-full);
		cursor: pointer;
		transition:
			border-color var(--duration-fast) var(--ease-out),
			background-color var(--duration-fast) var(--ease-out);
	}

	.tag-chip:hover {
		background: color-mix(in srgb, var(--tag-color, var(--color-text-secondary)) 20%, transparent);
	}

	.tag-chip-active {
		background: color-mix(in srgb, var(--tag-color, var(--color-text-secondary)) 25%, transparent);
		border-color: var(--tag-color, var(--color-accent-base));
	}

	.tag-chip-count {
		font-size: var(--font-size-xs);
		opacity: 0.6;
	}

	.tag-chip-sm {
		display: inline-flex;
		align-items: center;
		gap: var(--space-0_5);
		padding: 1px var(--space-1_5);
		font-size: 11px;
		color: var(--tag-color, var(--color-text-secondary));
		background: color-mix(in srgb, var(--tag-color, var(--color-text-secondary)) 10%, transparent);
		border-radius: var(--radius-full);
		white-space: nowrap;
	}

	.tag-remove {
		display: inline-flex;
		align-items: center;
		justify-content: center;
		width: 14px;
		height: 14px;
		border: none;
		background: none;
		color: inherit;
		opacity: 0.5;
		cursor: pointer;
		font-size: 12px;
		line-height: 1;
		padding: 0;
	}

	.tag-remove:hover {
		opacity: 1;
	}

	.tag-add-btn {
		display: inline-flex;
		align-items: center;
		padding: 1px var(--space-1_5);
		font-size: 11px;
		color: var(--color-text-tertiary);
		background: none;
		border: 1px dashed var(--color-border-subtle);
		border-radius: var(--radius-full);
		cursor: pointer;
	}

	.tag-add-btn:hover {
		color: var(--color-text-secondary);
		border-color: var(--color-border-default);
	}

	.tag-inline-input {
		width: 80px;
		padding: 1px var(--space-1_5);
		font-size: 11px;
		border: 1px solid var(--color-border-default);
		border-radius: var(--radius-full);
		background: var(--color-surface);
		color: var(--color-text-primary);
		outline: none;
	}

	.tag-inline-input:focus {
		border-color: var(--color-border-focus);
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

	.memory-view-toggle {
		display: flex;
		border: 1px solid var(--color-border-default);
		border-radius: var(--radius-md);
		overflow: hidden;
	}

	.view-toggle-btn {
		display: flex;
		align-items: center;
		justify-content: center;
		width: var(--space-10);
		height: var(--space-10);
		border: none;
		background: var(--color-surface);
		color: var(--color-text-tertiary);
		cursor: pointer;
		transition:
			color var(--duration-fast) var(--ease-out),
			background-color var(--duration-fast) var(--ease-out);
	}

	.view-toggle-btn:not(:last-child) {
		border-right: 1px solid var(--color-border-default);
	}

	.view-toggle-btn:hover {
		color: var(--color-text-primary);
	}

	.view-toggle-active {
		background: var(--color-accent-subtle-bg);
		color: var(--color-accent-text);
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
		color: var(--color-accent-text);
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
		color: var(--color-accent-text);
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
		color: var(--color-accent-text);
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

	.memory-card-tags {
		display: flex;
		align-items: center;
		gap: var(--space-1);
		flex-wrap: wrap;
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

	/* Timeline */
	.memory-timeline {
		display: flex;
		flex-direction: column;
		gap: var(--space-6);
		padding-left: var(--space-4);
		border-left: 2px solid var(--color-border-subtle);
	}

	.timeline-group {
		display: flex;
		flex-direction: column;
		gap: var(--space-3);
	}

	.timeline-group-header {
		display: flex;
		align-items: center;
		gap: var(--space-2);
		margin-left: calc(-1 * var(--space-4) - 5px);
	}

	.timeline-dot {
		width: 8px;
		height: 8px;
		border-radius: var(--radius-full);
		background: var(--color-accent-base);
		flex-shrink: 0;
	}

	.timeline-group-label {
		font-size: var(--font-size-sm);
		font-weight: var(--font-weight-semibold);
		color: var(--color-text-secondary);
		margin: 0;
	}

	.timeline-group-count {
		font-size: var(--font-size-xs);
		color: var(--color-text-disabled);
	}

	.timeline-group-facts {
		display: flex;
		flex-direction: column;
		gap: var(--space-2);
	}

	.timeline-card {
		display: flex;
		flex-direction: column;
		gap: var(--space-1_5);
		padding: var(--space-3);
		background: var(--color-surface);
		border: 1px solid var(--color-border-subtle);
		border-radius: var(--radius-md);
		transition: border-color var(--duration-fast) var(--ease-out);
	}

	.timeline-card:hover {
		border-color: var(--color-border-default);
	}

	.timeline-card-header {
		display: flex;
		align-items: center;
		gap: var(--space-2);
	}

	.timeline-card-source {
		font-size: var(--font-size-xs);
		padding: 1px var(--space-1_5);
		border-radius: var(--radius-sm);
	}

	.timeline-card-date {
		font-size: var(--font-size-xs);
		color: var(--color-text-tertiary);
	}

	.timeline-card-usage {
		font-size: var(--font-size-xs);
		color: var(--color-accent-text);
		background: var(--color-accent-subtle-bg);
		padding: 1px var(--space-1_5);
		border-radius: var(--radius-sm);
		margin-left: auto;
	}

	.timeline-card-content {
		font-size: var(--font-size-sm);
		color: var(--color-text-primary);
		line-height: var(--leading-relaxed);
		margin: 0;
		word-break: break-word;
	}

	.timeline-card-meta {
		display: flex;
		align-items: center;
		gap: var(--space-1_5);
		flex-wrap: wrap;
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

	.form-input {
		height: var(--space-10);
		padding: 0 var(--space-3);
		border: 1px solid var(--color-border-default);
		border-radius: var(--radius-md);
		background: var(--color-surface);
		font-size: var(--font-size-sm);
		color: var(--color-text-primary);
	}

	.form-input:focus {
		outline: none;
		border-color: var(--color-border-focus);
		box-shadow: 0 0 0 1px var(--color-border-focus);
	}

	.form-hint {
		font-size: var(--font-size-xs);
		color: var(--color-text-disabled);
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

	@media (prefers-reduced-motion: reduce) {
		.back-btn,
		.memory-card,
		.memory-card-actions,
		.memory-card-action,
		.memory-search,
		.category-tag,
		.tag-chip,
		.memory-usage-fill,
		.view-toggle-btn,
		.timeline-card {
			transition: none;
		}

		.memory-card-actions {
			opacity: 1;
		}
	}
</style>
