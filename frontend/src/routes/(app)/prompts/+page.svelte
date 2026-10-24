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
	import { onMount, onDestroy, untrack } from 'svelte';
	import { toast } from 'svelte-sonner';
	import { promptLibraryStore } from '#lib/promptLibrary/store.svelte.ts';
	import type {
		PromptTemplate,
		PromptVariableDefinition,
		PromptVisibility
	} from '#lib/promptLibrary/types.ts';
	import { formatTimestamp } from '#lib/utils/time.ts';
	import { displaySettingsStore } from '#lib/stores/displaySettings.svelte.ts';
	import Spinner from '#lib/components/Spinner.svelte';
	import Button from '#lib/components/Button.svelte';
	import ConfirmDialog from '#lib/components/ConfirmDialog.svelte';

	let showEditor = $state(false);
	let editingPrompt: PromptTemplate | null = $state(null);
	let formTitle = $state('');
	let formDescription = $state('');
	let formSystemComponent = $state('');
	let formUserComponent = $state('');
	let formCategory = $state('');
	let formVisibility: PromptVisibility = $state('PRIVATE');
	let formVariables: PromptVariableDefinition[] = $state([]);
	let saving = $state(false);
	let deleteTarget: PromptTemplate | null = $state(null);
	let searchInput = $state('');
	let searchTimeout: ReturnType<typeof setTimeout> | undefined;
	let categorySelectValue = $state('');

	const extractedVars = $derived(
		promptLibraryStore.extractVariableNames(formSystemComponent, formUserComponent)
	);

	$effect(() => {
		const names = extractedVars;
		const prev = untrack(() => formVariables);
		formVariables = names.map((name) => {
			const existing = prev.find((v) => v.name.toLowerCase() === name.toLowerCase());
			return existing ?? { name, label: null, description: null, defaultValue: null };
		});
	});

	onMount(() => {
		promptLibraryStore.loadPrompts();
		promptLibraryStore.loadCategories();
	});

	onDestroy(() => {
		clearTimeout(searchTimeout);
	});

	function handleEditorKeydown(e: KeyboardEvent) {
		if (e.key === 'Escape') {
			closeEditor();
		}
	}

	function handleSearch() {
		clearTimeout(searchTimeout);
		searchTimeout = setTimeout(() => {
			promptLibraryStore.setSearch(searchInput);
			promptLibraryStore.loadPrompts(0);
		}, 300);
	}

	function handleCategoryChange() {
		promptLibraryStore.setCategoryFilter(categorySelectValue);
		promptLibraryStore.loadPrompts(0);
	}

	function handlePageChange(page: number) {
		promptLibraryStore.loadPrompts(page);
	}

	function openCreateForm() {
		editingPrompt = null;
		formTitle = '';
		formDescription = '';
		formSystemComponent = '';
		formUserComponent = '';
		formCategory = '';
		formVisibility = 'PRIVATE';
		formVariables = [];
		showEditor = true;
	}

	function openEditForm(prompt: PromptTemplate) {
		editingPrompt = prompt;
		formTitle = prompt.title;
		formDescription = prompt.description ?? '';
		formSystemComponent = prompt.systemComponent ?? '';
		formUserComponent = prompt.userComponent ?? '';
		formCategory = prompt.category ?? '';
		formVisibility = prompt.visibility;
		formVariables = [...prompt.variables];
		showEditor = true;
	}

	function closeEditor() {
		showEditor = false;
		editingPrompt = null;
	}

	async function handleSubmit() {
		if (!formTitle.trim()) {
			toast.error('Title is required.');
			return;
		}
		if (!formSystemComponent.trim() && !formUserComponent.trim()) {
			toast.error('At least one component (system or user) is required.');
			return;
		}

		saving = true;
		try {
			const payload = {
				title: formTitle.trim(),
				description: formDescription.trim() || undefined,
				systemComponent: formSystemComponent.trim() || undefined,
				userComponent: formUserComponent.trim() || undefined,
				category: formCategory.trim() || undefined,
				visibility: formVisibility,
				variables: formVariables.length > 0 ? formVariables : undefined
			};

			if (editingPrompt) {
				await promptLibraryStore.updatePrompt(editingPrompt.id, payload);
				toast.success('Prompt updated.');
			} else {
				await promptLibraryStore.createPrompt(payload);
				toast.success('Prompt created.');
			}
			closeEditor();
		} catch {
			toast.error('Failed to save prompt.');
		} finally {
			saving = false;
		}
	}

	async function handleDelete() {
		if (!deleteTarget) return;
		try {
			await promptLibraryStore.deletePrompt(deleteTarget.id);
			toast.success('Prompt deleted.');
			deleteTarget = null;
		} catch {
			toast.error('Failed to delete prompt.');
		}
	}

	async function handleDuplicate(prompt: PromptTemplate) {
		try {
			await promptLibraryStore.duplicatePrompt(prompt.id);
			toast.success('Prompt duplicated.');
		} catch {
			toast.error('Failed to duplicate prompt.');
		}
	}

	function visibilityLabel(v: PromptVisibility): string {
		switch (v) {
			case 'PRIVATE':
				return 'Private';
			case 'PROJECT':
				return 'Project';
			case 'TENANT':
				return 'Organization';
		}
	}

	function visibilityClass(v: PromptVisibility): string {
		switch (v) {
			case 'PRIVATE':
				return 'badge-private';
			case 'PROJECT':
				return 'badge-project';
			case 'TENANT':
				return 'badge-tenant';
		}
	}
</script>

<div class="prompts-page">
	<header class="prompts-header">
		<div class="prompts-header-top">
			<h1>Prompt Library</h1>
			<Button variant="primary" size="sm" onclick={openCreateForm}>New prompt</Button>
		</div>

		<div class="prompts-filters">
			<input
				type="search"
				class="prompts-search"
				placeholder="Search prompts..."
				bind:value={searchInput}
				oninput={handleSearch}
				aria-label="Search prompts"
			/>
			<select
				class="prompts-category-filter"
				bind:value={categorySelectValue}
				onchange={handleCategoryChange}
				aria-label="Filter by category"
			>
				<option value="">All categories</option>
				{#each promptLibraryStore.categories as cat (cat)}
					<option value={cat}>{cat}</option>
				{/each}
			</select>
		</div>
	</header>

	{#if promptLibraryStore.isLoading}
		<div class="prompts-loading">
			<Spinner />
		</div>
	{:else if promptLibraryStore.error}
		<div class="prompts-error" role="alert">
			<p>{promptLibraryStore.error}</p>
			<Button variant="secondary" size="sm" onclick={() => promptLibraryStore.loadPrompts()}>
				Retry
			</Button>
		</div>
	{:else if promptLibraryStore.prompts.length === 0}
		<div class="prompts-empty">
			{#if promptLibraryStore.searchQuery || promptLibraryStore.categoryFilter}
				<p>No prompts match your filters.</p>
				<Button
					variant="secondary"
					size="sm"
					onclick={() => {
						searchInput = '';
						categorySelectValue = '';
						promptLibraryStore.setSearch('');
						promptLibraryStore.setCategoryFilter('');
						promptLibraryStore.loadPrompts(0);
					}}
				>
					Clear filters
				</Button>
			{:else}
				<p>No prompts yet. Create your first prompt to get started.</p>
				<Button variant="primary" size="sm" onclick={openCreateForm}>Create prompt</Button>
			{/if}
		</div>
	{:else}
		<ul class="prompts-list" role="list">
			{#each promptLibraryStore.prompts as prompt (prompt.id)}
				<li class="prompt-card">
					<div class="prompt-card-header">
						<h3 class="prompt-card-title">{prompt.title}</h3>
						<div class="prompt-card-badges">
							<span class="prompt-badge {visibilityClass(prompt.visibility)}">
								{visibilityLabel(prompt.visibility)}
							</span>
							{#if prompt.featured}
								<span class="prompt-badge badge-featured">Featured</span>
							{/if}
							{#if prompt.variables.length > 0}
								<span class="prompt-badge badge-vars">
									{prompt.variables.length} var{prompt.variables.length !== 1 ? 's' : ''}
								</span>
							{/if}
						</div>
					</div>

					{#if prompt.category}
						<span class="prompt-category">{prompt.category}</span>
					{/if}

					{#if prompt.description}
						<p class="prompt-description">{prompt.description}</p>
					{/if}

					<p class="prompt-preview">
						{#if prompt.userComponent}
							{prompt.userComponent.length > 150
								? prompt.userComponent.slice(0, 150) + '...'
								: prompt.userComponent}
						{:else if prompt.systemComponent}
							<span class="prompt-system-label">System:</span>
							{prompt.systemComponent.length > 150
								? prompt.systemComponent.slice(0, 150) + '...'
								: prompt.systemComponent}
						{/if}
					</p>

					<div class="prompt-card-footer">
						<span class="prompt-date">
							{formatTimestamp(prompt.updatedAt, displaySettingsStore.timestampFormat)}
						</span>
						<div class="prompt-card-actions">
							<button
								class="prompt-action-btn"
								onclick={() => openEditForm(prompt)}
								aria-label="Edit prompt"
							>
								Edit
							</button>
							<button
								class="prompt-action-btn"
								onclick={() => handleDuplicate(prompt)}
								aria-label="Duplicate prompt"
							>
								Duplicate
							</button>
							<button
								class="prompt-action-btn prompt-action-danger"
								onclick={() => {
									deleteTarget = prompt;
								}}
								aria-label="Delete prompt"
							>
								Delete
							</button>
						</div>
					</div>
				</li>
			{/each}
		</ul>

		{#if promptLibraryStore.totalPages > 1}
			<nav class="prompts-pagination" aria-label="Pagination">
				<button
					class="pagination-btn"
					disabled={promptLibraryStore.currentPage === 0}
					onclick={() => handlePageChange(promptLibraryStore.currentPage - 1)}
				>
					Previous
				</button>
				<span class="pagination-info">
					Page {promptLibraryStore.currentPage + 1} of {promptLibraryStore.totalPages}
				</span>
				<button
					class="pagination-btn"
					disabled={promptLibraryStore.currentPage >= promptLibraryStore.totalPages - 1}
					onclick={() => handlePageChange(promptLibraryStore.currentPage + 1)}
				>
					Next
				</button>
			</nav>
		{/if}
	{/if}
</div>

{#if showEditor}
	<div
		class="editor-overlay"
		role="dialog"
		aria-modal="true"
		aria-label="Prompt editor"
		tabindex="-1"
		onkeydown={handleEditorKeydown}
	>
		<div class="editor-panel">
			<header class="editor-header">
				<h2>{editingPrompt ? 'Edit Prompt' : 'New Prompt'}</h2>
				<button class="editor-close" onclick={closeEditor} aria-label="Close editor">
					&times;
				</button>
			</header>

			<form
				class="editor-form"
				onsubmit={(e) => {
					e.preventDefault();
					handleSubmit();
				}}
			>
				<div class="editor-field">
					<label for="prompt-title">Title</label>
					<input
						id="prompt-title"
						type="text"
						maxlength={120}
						bind:value={formTitle}
						placeholder="A short, descriptive name"
						required
					/>
				</div>

				<div class="editor-field">
					<label for="prompt-description">Description</label>
					<textarea
						id="prompt-description"
						bind:value={formDescription}
						placeholder="What this prompt does and when to use it"
						rows={2}></textarea>
				</div>

				<div class="editor-field">
					<label for="prompt-category">Category</label>
					<input
						id="prompt-category"
						type="text"
						maxlength={60}
						bind:value={formCategory}
						placeholder="e.g., writing, coding, analysis"
						list="category-suggestions"
					/>
					<datalist id="category-suggestions">
						{#each promptLibraryStore.categories as cat (cat)}
							<option value={cat}></option>
						{/each}
					</datalist>
				</div>

				<div class="editor-field">
					<label for="prompt-visibility">Visibility</label>
					<select id="prompt-visibility" bind:value={formVisibility}>
						<option value="PRIVATE">Private</option>
						<option value="PROJECT">Project</option>
						<option value="TENANT">Organization</option>
					</select>
				</div>

				<div class="editor-field">
					<label for="prompt-system">System component</label>
					<textarea
						id="prompt-system"
						bind:value={formSystemComponent}
						placeholder="Instructions injected as a system message"
						rows={4}></textarea>
				</div>

				<div class="editor-field">
					<label for="prompt-user">User component</label>
					<textarea
						id="prompt-user"
						bind:value={formUserComponent}
						placeholder="Text inserted into the message input"
						rows={4}></textarea>
				</div>

				{#if formVariables.length > 0}
					<div class="editor-variables">
						<h3>Variables ({formVariables.length})</h3>
						{#each formVariables as variable, i (variable.name)}
							<div class="variable-row">
								<span class="variable-name">{`{{${variable.name}}}`}</span>
								<input
									type="text"
									placeholder="Label"
									value={variable.label ?? ''}
									oninput={(e) => {
										formVariables[i] = {
											...variable,
											label: (e.target as HTMLInputElement).value || null
										};
									}}
								/>
								<input
									type="text"
									placeholder="Default value"
									value={variable.defaultValue ?? ''}
									oninput={(e) => {
										formVariables[i] = {
											...variable,
											defaultValue: (e.target as HTMLInputElement).value || null
										};
									}}
								/>
							</div>
						{/each}
					</div>
				{/if}

				<div class="editor-actions">
					<Button variant="secondary" size="sm" onclick={closeEditor} type="button">Cancel</Button>
					<Button variant="primary" size="sm" type="submit" loading={saving}>
						{editingPrompt ? 'Save changes' : 'Create prompt'}
					</Button>
				</div>
			</form>
		</div>
	</div>
{/if}

<ConfirmDialog
	open={deleteTarget !== null}
	title="Delete prompt"
	message="Are you sure you want to delete this prompt? This action cannot be undone."
	confirmLabel="Delete"
	variant="destructive"
	onconfirm={handleDelete}
	oncancel={() => {
		deleteTarget = null;
	}}
/>

<style>
	.prompts-page {
		max-width: 52rem;
		margin: 0 auto;
		padding: var(--space-6) var(--space-4);
	}

	.prompts-header {
		margin-bottom: var(--space-6);
	}

	.prompts-header-top {
		display: flex;
		align-items: center;
		justify-content: space-between;
		margin-bottom: var(--space-4);
	}

	.prompts-header-top h1 {
		font-size: var(--font-size-xl);
		font-weight: 600;
		color: var(--color-text-primary);
		margin: 0;
	}

	.prompts-filters {
		display: flex;
		gap: var(--space-3);
	}

	.prompts-search {
		flex: 1;
		padding: var(--space-2) var(--space-3);
		border: 1px solid var(--color-border-default);
		border-radius: var(--radius-md);
		background: var(--color-surface);
		color: var(--color-text-primary);
		font-size: var(--font-size-sm);
	}

	.prompts-search:focus {
		outline: 2px solid var(--color-border-focus);
		outline-offset: -1px;
	}

	.prompts-category-filter {
		padding: var(--space-2) var(--space-3);
		border: 1px solid var(--color-border-default);
		border-radius: var(--radius-md);
		background: var(--color-surface);
		color: var(--color-text-primary);
		font-size: var(--font-size-sm);
		min-width: 10rem;
	}

	.prompts-loading {
		display: flex;
		justify-content: center;
		padding: var(--space-12);
	}

	.prompts-error {
		text-align: center;
		padding: var(--space-8);
		color: var(--color-feedback-error);
	}

	.prompts-empty {
		text-align: center;
		padding: var(--space-12);
		color: var(--color-text-secondary);
	}

	.prompts-empty p {
		margin-bottom: var(--space-4);
	}

	.prompts-list {
		list-style: none;
		padding: 0;
		margin: 0;
		display: flex;
		flex-direction: column;
		gap: var(--space-3);
	}

	.prompt-card {
		padding: var(--space-4);
		border: 1px solid var(--color-border-default);
		border-radius: var(--radius-lg);
		background: var(--color-surface);
		transition: border-color 0.15s ease;
	}

	.prompt-card:hover {
		border-color: var(--color-border-strong);
	}

	.prompt-card-header {
		display: flex;
		align-items: flex-start;
		justify-content: space-between;
		gap: var(--space-2);
		margin-bottom: var(--space-1);
	}

	.prompt-card-title {
		font-size: var(--font-size-base);
		font-weight: 600;
		color: var(--color-text-primary);
		margin: 0;
		line-height: 1.4;
	}

	.prompt-card-badges {
		display: flex;
		gap: var(--space-1);
		flex-shrink: 0;
	}

	.prompt-badge {
		display: inline-flex;
		align-items: center;
		padding: var(--space-0_5) var(--space-2);
		border-radius: var(--radius-full);
		font-size: 0.6875rem;
		font-weight: 500;
		line-height: 1;
		white-space: nowrap;
	}

	.badge-private {
		background: var(--color-surface-elevated);
		color: var(--color-text-secondary);
	}

	.badge-project {
		background: oklch(0.92 0.04 200);
		color: oklch(0.35 0.08 200);
	}

	:global([data-theme='dark']) .badge-project {
		background: oklch(0.28 0.04 200);
		color: oklch(0.78 0.06 200);
	}

	.badge-tenant {
		background: oklch(0.92 0.06 250);
		color: oklch(0.35 0.1 250);
	}

	:global([data-theme='dark']) .badge-tenant {
		background: oklch(0.28 0.06 250);
		color: oklch(0.78 0.08 250);
	}

	.badge-featured {
		background: oklch(0.92 0.08 80);
		color: oklch(0.4 0.12 80);
	}

	:global([data-theme='dark']) .badge-featured {
		background: oklch(0.3 0.06 80);
		color: oklch(0.82 0.08 80);
	}

	.badge-vars {
		background: var(--color-surface-elevated);
		color: var(--color-text-tertiary);
	}

	.prompt-category {
		display: inline-block;
		font-size: var(--font-size-xs);
		color: var(--color-text-tertiary);
		margin-bottom: var(--space-1);
	}

	.prompt-description {
		font-size: var(--font-size-sm);
		color: var(--color-text-secondary);
		margin: var(--space-1) 0;
		line-height: 1.5;
	}

	.prompt-preview {
		font-size: var(--font-size-sm);
		color: var(--color-text-tertiary);
		margin: var(--space-2) 0 0;
		line-height: 1.5;
		font-style: italic;
	}

	.prompt-system-label {
		font-weight: 500;
		font-style: normal;
		color: var(--color-text-secondary);
	}

	.prompt-card-footer {
		display: flex;
		align-items: center;
		justify-content: space-between;
		margin-top: var(--space-3);
		padding-top: var(--space-3);
		border-top: 1px solid var(--color-border-default);
	}

	.prompt-date {
		font-size: var(--font-size-xs);
		color: var(--color-text-tertiary);
	}

	.prompt-card-actions {
		display: flex;
		gap: var(--space-2);
	}

	.prompt-action-btn {
		padding: var(--space-1) var(--space-2);
		border: none;
		border-radius: var(--radius-sm);
		background: transparent;
		color: var(--color-text-secondary);
		font-size: var(--font-size-xs);
		cursor: pointer;
		transition:
			color 0.15s ease,
			background 0.15s ease;
	}

	.prompt-action-btn:hover {
		background: var(--color-surface-elevated);
		color: var(--color-text-primary);
	}

	.prompt-action-btn:focus-visible {
		outline: 2px solid var(--color-border-focus);
		outline-offset: 1px;
	}

	.prompt-action-danger:hover {
		color: var(--color-feedback-error);
	}

	.prompts-pagination {
		display: flex;
		align-items: center;
		justify-content: center;
		gap: var(--space-4);
		margin-top: var(--space-6);
	}

	.pagination-btn {
		padding: var(--space-2) var(--space-4);
		border: 1px solid var(--color-border-default);
		border-radius: var(--radius-md);
		background: var(--color-surface);
		color: var(--color-text-primary);
		font-size: var(--font-size-sm);
		cursor: pointer;
	}

	.pagination-btn:disabled {
		opacity: 0.5;
		cursor: not-allowed;
	}

	.pagination-btn:not(:disabled):hover {
		background: var(--color-surface-elevated);
	}

	.pagination-info {
		font-size: var(--font-size-sm);
		color: var(--color-text-secondary);
	}

	/* Editor overlay */
	.editor-overlay {
		position: fixed;
		inset: 0;
		z-index: var(--z-modal);
		display: flex;
		align-items: center;
		justify-content: center;
		background: var(--color-overlay);
	}

	.editor-panel {
		width: min(40rem, calc(100vw - var(--space-8)));
		max-height: calc(100vh - var(--space-8));
		overflow-y: auto;
		background: var(--color-surface);
		border-radius: var(--radius-lg);
		border: 1px solid var(--color-border-default);
		box-shadow: var(--shadow-xl);
	}

	.editor-header {
		display: flex;
		align-items: center;
		justify-content: space-between;
		padding: var(--space-4) var(--space-5);
		border-bottom: 1px solid var(--color-border-default);
	}

	.editor-header h2 {
		font-size: var(--font-size-lg);
		font-weight: 600;
		color: var(--color-text-primary);
		margin: 0;
	}

	.editor-close {
		width: 2rem;
		height: 2rem;
		display: flex;
		align-items: center;
		justify-content: center;
		border: none;
		border-radius: var(--radius-sm);
		background: transparent;
		color: var(--color-text-secondary);
		font-size: var(--font-size-xl);
		cursor: pointer;
	}

	.editor-close:hover {
		background: var(--color-surface-elevated);
	}

	.editor-form {
		padding: var(--space-5);
		display: flex;
		flex-direction: column;
		gap: var(--space-4);
	}

	.editor-field {
		display: flex;
		flex-direction: column;
		gap: var(--space-1);
	}

	.editor-field label {
		font-size: var(--font-size-sm);
		font-weight: 500;
		color: var(--color-text-secondary);
	}

	.editor-field input,
	.editor-field textarea,
	.editor-field select {
		padding: var(--space-2) var(--space-3);
		border: 1px solid var(--color-border-default);
		border-radius: var(--radius-md);
		background: var(--color-bg);
		color: var(--color-text-primary);
		font-size: var(--font-size-sm);
		font-family: inherit;
	}

	.editor-field input:focus,
	.editor-field textarea:focus,
	.editor-field select:focus {
		outline: 2px solid var(--color-border-focus);
		outline-offset: -1px;
	}

	.editor-field textarea {
		resize: vertical;
		min-height: 4rem;
	}

	.editor-variables {
		border: 1px solid var(--color-border-default);
		border-radius: var(--radius-md);
		padding: var(--space-3);
	}

	.editor-variables h3 {
		font-size: var(--font-size-sm);
		font-weight: 600;
		color: var(--color-text-primary);
		margin: 0 0 var(--space-2);
	}

	.variable-row {
		display: grid;
		grid-template-columns: 8rem 1fr 1fr;
		gap: var(--space-2);
		align-items: center;
		margin-bottom: var(--space-2);
	}

	.variable-row:last-child {
		margin-bottom: 0;
	}

	.variable-name {
		font-size: var(--font-size-sm);
		font-family: var(--font-mono, monospace);
		color: var(--color-accent);
		font-weight: 500;
	}

	.variable-row input {
		padding: var(--space-1_5) var(--space-2);
		border: 1px solid var(--color-border-default);
		border-radius: var(--radius-sm);
		background: var(--color-bg);
		color: var(--color-text-primary);
		font-size: var(--font-size-xs);
	}

	.variable-row input:focus {
		outline: 2px solid var(--color-border-focus);
		outline-offset: -1px;
	}

	.editor-actions {
		display: flex;
		justify-content: flex-end;
		gap: var(--space-2);
		padding-top: var(--space-2);
		border-top: 1px solid var(--color-border-default);
	}

	@media (max-width: 640px) {
		.prompts-filters {
			flex-direction: column;
		}

		.prompt-card-header {
			flex-direction: column;
		}

		.variable-row {
			grid-template-columns: 1fr;
		}
	}

	@media (prefers-reduced-motion: reduce) {
		.prompt-card,
		.prompt-action-btn {
			transition: none;
		}
	}
</style>
