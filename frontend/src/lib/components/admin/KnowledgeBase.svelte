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
	import { modalFocus } from '#lib/components/modal-focus.ts';
	import { onMount, onDestroy } from 'svelte';
	import { goto } from '$app/navigation';
	import { toast } from 'svelte-sonner';
	import * as corpusApi from '#lib/corpus/api.ts';
	import type { Corpus } from '#lib/corpus/types.ts';
	import { formatFileSize } from '#lib/upload/types.ts';
	import { formatTimestamp } from '#lib/utils/time.ts';
	import { displaySettingsStore } from '#lib/stores/displaySettings.svelte.ts';
	import Spinner from '../Spinner.svelte';
	import Button from '../Button.svelte';
	import ConfirmDialog from '../ConfirmDialog.svelte';

	let corpora = $state<Corpus[]>([]);
	let loading = $state(true);
	let error = $state('');
	let totalPages = $state(0);
	let currentPage = $state(0);
	const pageSize = 20;

	let searchInput = $state('');
	let searchTimeout: ReturnType<typeof setTimeout> | undefined;

	let showForm = $state(false);
	let formName = $state('');
	let formDescription = $state('');
	let saving = $state(false);

	let deleteTarget: Corpus | null = $state(null);

	onMount(() => {
		loadList();
	});

	import { authService } from '#lib/auth/service.svelte.ts';
	const session = authService.createSessionGuard();
	let revision = 0;
	onDestroy(() => {
		revision++;
		clearTimeout(searchTimeout);
	});

	async function loadList(page = 0) {
		clearTimeout(searchTimeout);
		const request = ++revision;
		const current = () => request === revision && session.isValid();
		loading = true;
		error = '';
		try {
			const result = await corpusApi.listCorporaAdmin({
				page,
				size: pageSize,
				search: searchInput || undefined
			});
			if (!current()) return;
			corpora = result.content;
			totalPages = result.totalPages;
			currentPage = result.number;
		} catch (err) {
			if (current()) error = err instanceof Error ? err.message : 'Failed to load collections';
		} finally {
			if (current()) loading = false;
		}
	}

	function handleSearch() {
		revision++;
		clearTimeout(searchTimeout);
		searchTimeout = setTimeout(() => {
			loadList(0);
		}, 300);
	}

	function clearSearch() {
		searchInput = '';
		loadList(0);
	}

	function openCreateForm() {
		formName = '';
		formDescription = '';
		showForm = true;
	}

	function closeForm() {
		showForm = false;
		formName = '';
		formDescription = '';
	}

	async function handleCreate() {
		if (!formName.trim() || saving) return;
		saving = true;
		try {
			await corpusApi.createCorpus({
				name: formName.trim(),
				scope: 'TENANT_SHARED',
				description: formDescription.trim() || undefined
			});
			toast.success('Collection created');
			closeForm();
			await loadList(currentPage);
		} catch {
			toast.error('Failed to create collection');
		} finally {
			saving = false;
		}
	}

	async function handleToggleEnabled(corpus: Corpus) {
		const newEnabled = !corpus.enabled;
		try {
			await corpusApi.toggleEnabled(corpus.id, newEnabled);
			toast.success(newEnabled ? 'Collection enabled' : 'Collection disabled');
			await loadList(currentPage);
		} catch {
			toast.error('Failed to update collection status');
		}
	}

	async function confirmDelete() {
		if (!deleteTarget) return;
		try {
			await corpusApi.deleteCorpus(deleteTarget.id);
			toast.success('Collection deleted');
			deleteTarget = null;
			await loadList(currentPage);
		} catch {
			toast.error('Failed to delete collection');
			deleteTarget = null;
		}
	}

	function handleManage(corpus: Corpus) {
		goto(`/collections/${corpus.id}`);
	}

	function formatUpdated(date: string): string {
		return formatTimestamp(date, displaySettingsStore.timestampFormat);
	}
</script>

<div class="kb-panel">
	<div class="kb-toolbar">
		<div class="kb-search">
			<svg
				class="kb-search-icon"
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
				<circle cx="11" cy="11" r="8" />
				<line x1="21" y1="21" x2="16.65" y2="16.65" />
			</svg>
			<input
				class="kb-search-input"
				type="text"
				placeholder="Search collections..."
				bind:value={searchInput}
				oninput={handleSearch}
			/>
			{#if searchInput}
				<button
					type="button"
					class="kb-search-clear"
					onclick={clearSearch}
					aria-label="Clear search">&times;</button
				>
			{/if}
		</div>
		<Button variant="primary" size="sm" onclick={openCreateForm}>New</Button>
	</div>

	{#if loading}
		<div class="kb-loading">
			<Spinner size="sm" />
		</div>
	{:else if error}
		<div class="kb-message">
			<p>{error}</p>
			<Button variant="secondary" size="sm" onclick={() => loadList()}>Retry</Button>
		</div>
	{:else if corpora.length === 0}
		<div class="kb-message">
			{#if searchInput}
				<p>No matching collections</p>
			{:else}
				<p>No organization collections yet. Create one to share documents across your team.</p>
			{/if}
		</div>
	{:else}
		<div class="kb-list">
			{#each corpora as corpus (corpus.id)}
				<div class="kb-card" class:kb-card-disabled={!corpus.enabled}>
					<div class="kb-card-body">
						<div class="kb-card-header">
							<span class="kb-card-name">{corpus.name}</span>
							<span
								class="kb-card-badge"
								class:badge-enabled={corpus.enabled}
								class:badge-disabled={!corpus.enabled}
							>
								{corpus.enabled ? 'Enabled' : 'Disabled'}
							</span>
						</div>
						{#if corpus.description}
							<p class="kb-card-description">{corpus.description}</p>
						{/if}
						<div class="kb-card-meta">
							<span>{corpus.fileCount} {corpus.fileCount === 1 ? 'file' : 'files'}</span>
							<span class="kb-meta-sep">&middot;</span>
							<span>{formatFileSize(corpus.totalSizeBytes)}</span>
							<span class="kb-meta-sep">&middot;</span>
							<span>{formatUpdated(corpus.updatedAt)}</span>
						</div>
					</div>
					<div class="kb-card-actions">
						<button
							type="button"
							class="kb-toggle"
							class:kb-toggle-on={corpus.enabled}
							onclick={() => handleToggleEnabled(corpus)}
							aria-label="{corpus.enabled ? 'Disable' : 'Enable'} collection"
							title={corpus.enabled ? 'Disable' : 'Enable'}
						>
							<span class="kb-toggle-track">
								<span class="kb-toggle-thumb"></span>
							</span>
						</button>
						<Button variant="ghost" size="sm" onclick={() => handleManage(corpus)}>Manage</Button>
						<button
							type="button"
							class="kb-action-btn kb-action-danger"
							onclick={() => (deleteTarget = corpus)}
							aria-label="Delete collection"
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

		{#if totalPages > 1}
			<div class="kb-pagination">
				<Button
					variant="ghost"
					size="sm"
					disabled={currentPage === 0}
					onclick={() => loadList(currentPage - 1)}
				>
					Previous
				</Button>
				<span class="kb-pagination-info">
					Page {currentPage + 1} of {totalPages}
				</span>
				<Button
					variant="ghost"
					size="sm"
					disabled={currentPage >= totalPages - 1}
					onclick={() => loadList(currentPage + 1)}
				>
					Next
				</Button>
			</div>
		{/if}
	{/if}
</div>

<!-- Create dialog -->
{#if showForm}
	<div
		class="kb-backdrop"
		onclick={() => {
			if (!saving) closeForm();
		}}
		role="presentation"
	></div>
	<div
		class="kb-dialog"
		role="dialog"
		aria-modal="true"
		aria-labelledby="kb-form-title"
		tabindex="-1"
		use:modalFocus={() => {
			if (!saving) closeForm();
		}}
	>
		<h3 id="kb-form-title" class="kb-dialog-title">New organization collection</h3>
		<form
			onsubmit={(e) => {
				e.preventDefault();
				handleCreate();
			}}
			class="kb-form"
		>
			<div class="kb-form-field">
				<label for="kb-name" class="kb-form-label">Name</label>
				<input
					id="kb-name"
					type="text"
					class="kb-form-input"
					maxlength="120"
					placeholder="Collection name"
					bind:value={formName}
					disabled={saving}
					required
				/>
			</div>
			<div class="kb-form-field">
				<label for="kb-description" class="kb-form-label">Description</label>
				<textarea
					id="kb-description"
					class="kb-form-textarea"
					rows="3"
					maxlength="1000"
					placeholder="Optional description"
					bind:value={formDescription}
					disabled={saving}></textarea>
			</div>
			<div class="kb-form-actions">
				<Button variant="secondary" size="sm" type="button" onclick={closeForm} disabled={saving}
					>Cancel</Button
				>
				<Button
					type="submit"
					variant="primary"
					size="sm"
					loading={saving}
					disabled={!formName.trim()}
				>
					Create
				</Button>
			</div>
		</form>
	</div>
{/if}

<ConfirmDialog
	open={deleteTarget !== null}
	title="Delete collection"
	message="This collection and all its documents will be permanently deleted. This action cannot be undone."
	confirmLabel="Delete"
	variant="destructive"
	onconfirm={confirmDelete}
	oncancel={() => (deleteTarget = null)}
/>

<style>
	.kb-panel {
		display: flex;
		flex-direction: column;
		gap: var(--space-3);
	}

	.kb-toolbar {
		display: flex;
		gap: var(--space-2);
		align-items: center;
	}

	.kb-search {
		min-width: 0;
		flex: 1;
		display: flex;
		align-items: center;
		gap: var(--space-2);
		padding: 0 var(--space-2_5);
		height: var(--space-9);
		background: var(--color-surface);
		border: 1px solid var(--color-border-default);
		border-radius: var(--radius-md);
		transition:
			border-color var(--duration-fast) var(--ease-out),
			box-shadow var(--duration-fast) var(--ease-out);
	}

	.kb-search:focus-within {
		border-color: var(--color-border-focus);
		box-shadow: 0 0 0 1px var(--color-border-focus);
	}

	.kb-search-icon {
		color: var(--color-text-tertiary);
		flex-shrink: 0;
	}

	.kb-search-input {
		flex: 1;
		background: none;
		border: none;
		outline: none;
		font-size: var(--font-size-sm);
		color: var(--color-text-primary);
	}

	.kb-search-input::placeholder {
		color: var(--color-text-tertiary);
	}

	.kb-search-clear {
		background: none;
		border: none;
		color: var(--color-text-tertiary);
		cursor: pointer;
		font-size: var(--font-size-base);
		padding: 0 var(--space-1);
	}

	.kb-search-clear:hover {
		color: var(--color-text-secondary);
	}

	.kb-loading {
		display: flex;
		justify-content: center;
		padding: var(--space-6) 0;
	}

	.kb-message {
		text-align: center;
		padding: var(--space-6) var(--space-4);
		display: flex;
		flex-direction: column;
		align-items: center;
		gap: var(--space-2);
	}

	.kb-message p {
		font-size: var(--font-size-sm);
		color: var(--color-text-tertiary);
		margin: 0;
	}

	.kb-list {
		display: flex;
		flex-direction: column;
		gap: var(--space-2);
	}

	.kb-card {
		display: flex;
		flex-wrap: wrap;
		gap: var(--space-3);
		padding: var(--space-3) var(--space-4);
		background: var(--color-surface);
		border: 1px solid var(--color-border-subtle);
		border-radius: var(--radius-md);
		transition: border-color var(--duration-fast) var(--ease-out);
	}

	.kb-card:hover {
		border-color: var(--color-border-default);
	}

	.kb-card-disabled {
		opacity: 0.6;
	}

	.kb-card-body {
		flex: 1 1 min(100%, 13rem);
		min-width: 0;
		display: flex;
		flex-direction: column;
		gap: var(--space-1);
	}

	.kb-card-header {
		display: flex;
		flex-wrap: wrap;
		align-items: center;
		gap: var(--space-2);
	}

	.kb-card-name {
		font-size: var(--font-size-sm);
		font-weight: var(--font-weight-medium);
		color: var(--color-text-primary);
		overflow-wrap: anywhere;
	}

	.kb-card-badge {
		font-size: var(--font-size-xs);
		padding: var(--space-0_5) var(--space-1_5);
		border-radius: var(--radius-sm);
		font-weight: var(--font-weight-medium);
		line-height: 1;
		white-space: nowrap;
	}

	.badge-enabled {
		color: var(--color-feedback-success-fg, #16a34a);
		background: color-mix(in srgb, var(--color-feedback-success-fg, #16a34a) 10%, transparent);
	}

	.badge-disabled {
		color: var(--color-text-tertiary);
		background: var(--color-surface-elevated);
	}

	.kb-card-description {
		font-size: var(--font-size-xs);
		color: var(--color-text-secondary);
		margin: 0;
		overflow-wrap: anywhere;
	}

	.kb-card-meta {
		display: flex;
		flex-wrap: wrap;
		align-items: center;
		gap: var(--space-1);
		font-size: var(--font-size-xs);
		color: var(--color-text-tertiary);
	}

	.kb-meta-sep {
		color: var(--color-text-disabled);
	}

	.kb-card-actions {
		display: flex;
		flex-wrap: wrap;
		align-items: center;
		gap: var(--space-1);
		max-width: 100%;
	}

	.kb-toggle {
		display: flex;
		align-items: center;
		justify-content: center;
		background: none;
		border: none;
		padding: var(--space-1);
		cursor: pointer;
	}

	.kb-toggle:focus-visible {
		outline: 2px solid var(--color-border-focus);
		outline-offset: 2px;
		border-radius: var(--radius-sm);
	}

	.kb-toggle-track {
		display: block;
		width: 28px;
		height: 16px;
		border-radius: var(--radius-full);
		background: var(--color-border-default);
		position: relative;
		transition: background-color var(--duration-fast) var(--ease-out);
	}

	.kb-toggle-on .kb-toggle-track {
		background: var(--color-accent-base);
	}

	.kb-toggle-thumb {
		display: block;
		width: 12px;
		height: 12px;
		border-radius: var(--radius-full);
		background: var(--color-surface-elevated);
		position: absolute;
		top: 2px;
		left: 2px;
		transition: transform var(--duration-fast) var(--ease-out);
		box-shadow: 0 1px 2px rgba(0, 0, 0, 0.1);
	}

	.kb-toggle-on .kb-toggle-thumb {
		transform: translateX(12px);
	}

	.kb-action-btn {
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

	.kb-action-btn:hover {
		background: var(--color-state-hover-bg);
	}

	.kb-action-danger:hover {
		color: var(--color-feedback-error-fg);
	}

	.kb-action-btn:focus-visible {
		outline: 2px solid var(--color-border-focus);
		outline-offset: 1px;
	}

	.kb-pagination {
		display: flex;
		align-items: center;
		justify-content: center;
		gap: var(--space-3);
		padding: var(--space-2) 0;
	}

	.kb-pagination-info {
		font-size: var(--font-size-sm);
		color: var(--color-text-tertiary);
	}

	/* Dialog */
	.kb-backdrop {
		position: fixed;
		inset: 0;
		background-color: var(--color-overlay);
		z-index: var(--z-modal);
		backdrop-filter: blur(var(--blur-sm));
	}

	.kb-dialog {
		max-height: 85dvh;
		overflow-y: auto;
		position: fixed;
		top: 50%;
		left: 50%;
		transform: translate(-50%, -50%);
		width: calc(100% - var(--space-8));
		max-width: 440px;
		background: var(--color-surface-elevated);
		border-radius: var(--radius-lg);
		box-shadow: var(--shadow-lg);
		padding: var(--space-5);
		z-index: calc(var(--z-modal) + 1);
		display: flex;
		flex-direction: column;
		gap: var(--space-4);
	}

	.kb-dialog-title {
		font-size: var(--font-size-base);
		font-weight: var(--font-weight-semibold);
		color: var(--color-text-primary);
		margin: 0;
	}

	.kb-form {
		display: flex;
		flex-direction: column;
		gap: var(--space-3);
	}

	.kb-form-field {
		display: flex;
		flex-direction: column;
		gap: var(--space-1);
	}

	.kb-form-label {
		font-size: var(--font-size-sm);
		font-weight: var(--font-weight-medium);
		color: var(--color-text-secondary);
	}

	.kb-form-input {
		height: var(--space-10);
		padding: 0 var(--space-3);
		border: 1px solid var(--color-border-default);
		border-radius: var(--radius-md);
		background: var(--color-surface);
		font-size: var(--font-size-sm);
		color: var(--color-text-primary);
	}

	.kb-form-input:focus {
		outline: none;
		border-color: var(--color-border-focus);
		box-shadow: 0 0 0 1px var(--color-border-focus);
	}

	.kb-form-input::placeholder {
		color: var(--color-text-tertiary);
	}

	.kb-form-textarea {
		width: 100%;
		padding: var(--space-2_5) var(--space-3);
		border: 1px solid var(--color-border-default);
		border-radius: var(--radius-md);
		background: var(--color-surface);
		font-size: var(--font-size-sm);
		color: var(--color-text-primary);
		resize: vertical;
		min-height: 72px;
		line-height: var(--leading-relaxed);
		font-family: inherit;
	}

	.kb-form-textarea:focus {
		outline: none;
		border-color: var(--color-border-focus);
		box-shadow: 0 0 0 1px var(--color-border-focus);
	}

	.kb-form-textarea::placeholder {
		color: var(--color-text-tertiary);
	}

	.kb-form-actions {
		display: flex;
		justify-content: flex-end;
		gap: var(--space-2);
	}

	@media (prefers-reduced-motion: reduce) {
		.kb-search,
		.kb-card,
		.kb-toggle-track,
		.kb-toggle-thumb,
		.kb-action-btn {
			transition: none;
		}
	}
</style>
