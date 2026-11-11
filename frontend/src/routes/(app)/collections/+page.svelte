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
	import { resolve } from '$app/paths';
	import { toast } from 'svelte-sonner';
	import { corpusStore } from '#lib/corpus/store.svelte.ts';
	import { SCOPE_LABELS } from '#lib/corpus/types.ts';
	import type { Corpus, CorpusScope, CreateCorpusRequest } from '#lib/corpus/types.ts';
	import { authService } from '#lib/auth/service.svelte.ts';
	import { formatTimestamp } from '#lib/utils/time.ts';
	import { displaySettingsStore } from '#lib/stores/displaySettings.svelte.ts';
	import Spinner from '#lib/components/Spinner.svelte';
	import Button from '#lib/components/Button.svelte';
	import ConfirmDialog from '#lib/components/ConfirmDialog.svelte';
	import { formatFileSize } from '#lib/upload/types.ts';

	const isAdmin = $derived(
		authService.user?.role === 'ADMIN' || authService.user?.role === 'SYSTEM_ADMIN'
	);

	let showForm = $state(false);
	let editingCorpus: Corpus | null = $state(null);
	let formName = $state('');
	let formDescription = $state('');
	let saving = $state(false);
	let deleting = $state(false);
	let deleteTarget: Corpus | null = $state(null);

	let searchInput = $state('');
	let searchTimeout: ReturnType<typeof setTimeout> | undefined;

	function autoFocusDialog(node: HTMLElement) {
		const input = node.querySelector<HTMLInputElement>('input, textarea, select');
		if (input) {
			input.focus();
		} else {
			node.focus();
		}
	}

	onMount(() => {
		corpusStore.loadPersonalCorpora();
		corpusStore.loadOrgCorpora();
		return () => clearTimeout(searchTimeout);
	});

	function handleSearch() {
		clearTimeout(searchTimeout);
		searchTimeout = setTimeout(() => {
			corpusStore.setSearch(searchInput);
		}, 300);
	}

	function handlePersonalPageChange(page: number) {
		corpusStore.loadPersonalCorpora(page);
	}

	function handleOrgPageChange(page: number) {
		corpusStore.loadOrgCorpora(page);
	}

	function openCreateForm() {
		editingCorpus = null;
		formName = '';
		formDescription = '';
		showForm = true;
	}

	function openEditForm(corpus: Corpus) {
		editingCorpus = corpus;
		formName = corpus.name;
		formDescription = corpus.description ?? '';
		showForm = true;
	}

	function closeForm() {
		showForm = false;
		editingCorpus = null;
		formName = '';
		formDescription = '';
	}

	async function handleSubmit() {
		if (!formName.trim() || saving) return;
		saving = true;
		try {
			if (editingCorpus) {
				const result = await corpusStore.updateCorpus(editingCorpus.id, {
					name: formName.trim(),
					description: formDescription.trim() || undefined
				});
				if (result) {
					toast.success('Collection updated');
					closeForm();
				} else {
					toast.error('Failed to update collection');
				}
			} else {
				const req: CreateCorpusRequest = {
					name: formName.trim(),
					scope: 'USER_PRIVATE',
					description: formDescription.trim() || undefined
				};
				const result = await corpusStore.createCorpus(req);
				if (result) {
					toast.success('Collection created');
					closeForm();
				} else {
					toast.error('Failed to create collection');
				}
			}
		} catch {
			toast.error(editingCorpus ? 'Failed to update collection' : 'Failed to create collection');
		} finally {
			saving = false;
		}
	}

	function handleDeleteRequest(corpus: Corpus) {
		deleteTarget = corpus;
	}

	async function confirmDelete() {
		if (!deleteTarget || deleting) return;
		deleting = true;
		try {
			const success = await corpusStore.deleteCorpus(deleteTarget.id);
			if (success) {
				toast.success('Collection deleted');
			} else {
				toast.error('Failed to delete collection');
			}
		} catch {
			toast.error('Failed to delete collection');
		} finally {
			deleting = false;
		}
		deleteTarget = null;
	}

	function cancelDelete() {
		deleteTarget = null;
	}

	async function handleToggleEnabled(corpus: Corpus) {
		const newState = !corpus.enabled;
		const success = await corpusStore.toggleEnabled(corpus.id, newState);
		if (success) {
			toast.success(newState ? 'Collection enabled' : 'Collection disabled');
		} else {
			toast.error('Failed to update collection status');
		}
	}

	function scopeLabel(scope: CorpusScope): string {
		return SCOPE_LABELS[scope] ?? scope;
	}

	function formatUpdated(date: string): string {
		return formatTimestamp(date, displaySettingsStore.timestampFormat);
	}
</script>

<div class="collections-page">
	<div class="collections-header">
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
		<div class="collections-header-text">
			<h1 class="collections-title">Collections</h1>
		</div>
		<div class="collections-header-actions">
			<Button variant="primary" size="sm" onclick={openCreateForm}>New Collection</Button>
		</div>
	</div>

	<div class="collections-toolbar">
		<div class="collections-search">
			<svg
				class="collections-search-icon"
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
				class="collections-search-input"
				placeholder="Search collections..."
				bind:value={searchInput}
				oninput={handleSearch}
			/>
			{#if searchInput}
				<button
					type="button"
					class="collections-search-clear"
					onclick={() => {
						clearTimeout(searchTimeout);
						searchInput = '';
						corpusStore.setSearch('');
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
	</div>

	{#if corpusStore.error}
		<div class="collections-empty">
			<p>{corpusStore.error}</p>
			<Button
				variant="secondary"
				size="sm"
				onclick={() => {
					corpusStore.loadPersonalCorpora();
					corpusStore.loadOrgCorpora();
				}}>Retry</Button
			>
		</div>
	{:else}
		<!-- Personal collections group -->
		<div class="collection-group">
			<div class="collection-group-header">
				<h2 class="collection-group-title">Personal collections</h2>
				{#if corpusStore.personalTotalElements > 0}
					<span class="group-count">{corpusStore.personalTotalElements}</span>
				{/if}
			</div>

			{#if corpusStore.isLoadingPersonal}
				<div class="collections-loading">
					<Spinner size="md" />
				</div>
			{:else if corpusStore.personalCorpora.length === 0}
				<div class="collections-empty-group">
					{#if searchInput}
						<p>No matching personal collections</p>
					{:else}
						<svg
							class="collections-empty-icon"
							width="32"
							height="32"
							viewBox="0 0 24 24"
							fill="none"
							stroke="currentColor"
							stroke-width="1.5"
							stroke-linecap="round"
							stroke-linejoin="round"
							aria-hidden="true"
						>
							<path
								d="M22 19a2 2 0 0 1-2 2H4a2 2 0 0 1-2-2V5a2 2 0 0 1 2-2h5l2 3h9a2 2 0 0 1 2 2z"
							/>
						</svg>
						<p>No personal collections yet</p>
						<p class="collections-empty-hint">
							Create a collection to organize your documents for AI retrieval.
						</p>
						<Button variant="primary" size="sm" onclick={openCreateForm}>
							Create your first collection
						</Button>
					{/if}
				</div>
			{:else}
				<div class="collections-list" role="list">
					{#each corpusStore.personalCorpora as corpus (corpus.id)}
						<div
							class="collection-card"
							class:collection-card-disabled={!corpus.enabled}
							role="listitem"
						>
							<div class="collection-card-body">
								<div class="collection-card-header">
									<a
										href={resolve('/(app)/collections/[id]', { id: corpus.id })}
										class="collection-card-name"
										onclick={(e) => {
											e.preventDefault();
											goto(`/collections/${corpus.id}`);
										}}
									>
										{corpus.name}
									</a>
									<span class="collection-scope-badge scope-personal">
										{scopeLabel(corpus.scope)}
									</span>
								</div>
								{#if corpus.description}
									<p class="collection-card-description">{corpus.description}</p>
								{/if}
								<div class="collection-card-meta">
									<span
										class="collection-card-status"
										class:status-enabled={corpus.enabled}
										class:status-disabled={!corpus.enabled}
									>
										{corpus.enabled ? 'Enabled' : 'Disabled'}
									</span>
									<span class="collection-card-file-count">
										{corpus.fileCount}
										{corpus.fileCount === 1 ? 'file' : 'files'}
									</span>
									<span class="collection-card-size">
										{formatFileSize(corpus.totalSizeBytes)}
									</span>
									<span class="collection-card-updated">
										{formatUpdated(corpus.updatedAt)}
									</span>
								</div>
							</div>
							<div class="collection-card-actions">
								<button
									type="button"
									class="collection-toggle"
									class:collection-toggle-on={corpus.enabled}
									onclick={() => handleToggleEnabled(corpus)}
									aria-label="{corpus.enabled ? 'Disable' : 'Enable'} collection"
									title="{corpus.enabled ? 'Disable' : 'Enable'} collection"
								>
									<span class="collection-toggle-track">
										<span class="collection-toggle-thumb"></span>
									</span>
								</button>
								<button
									type="button"
									class="collection-card-action"
									onclick={() => openEditForm(corpus)}
									aria-label="Edit collection"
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
									class="collection-card-action collection-card-action-danger"
									onclick={() => handleDeleteRequest(corpus)}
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

				{#if corpusStore.personalTotalPages > 1}
					<div class="collections-pagination">
						<Button
							variant="ghost"
							size="sm"
							disabled={corpusStore.personalCurrentPage === 0}
							onclick={() => handlePersonalPageChange(corpusStore.personalCurrentPage - 1)}
						>
							Previous
						</Button>
						<span class="collections-pagination-info">
							Page {corpusStore.personalCurrentPage + 1} of {corpusStore.personalTotalPages}
						</span>
						<Button
							variant="ghost"
							size="sm"
							disabled={corpusStore.personalCurrentPage >= corpusStore.personalTotalPages - 1}
							onclick={() => handlePersonalPageChange(corpusStore.personalCurrentPage + 1)}
						>
							Next
						</Button>
					</div>
				{/if}
			{/if}
		</div>

		<!-- Organization collections group -->
		{#if isAdmin || corpusStore.orgTotalElements > 0}
			<div class="collection-group">
				<div class="collection-group-header">
					<h2 class="collection-group-title">Organization collections</h2>
					{#if corpusStore.orgTotalElements > 0}
						<span class="group-count">{corpusStore.orgTotalElements}</span>
					{/if}
				</div>

				{#if corpusStore.isLoadingOrg}
					<div class="collections-loading">
						<Spinner size="md" />
					</div>
				{:else if corpusStore.orgCorpora.length === 0}
					<div class="collections-empty-group">
						{#if searchInput}
							<p>No matching organization collections</p>
						{:else}
							<p>No organization collections available</p>
							{#if isAdmin}
								<p class="collections-empty-hint">
									Create shared collections in Settings &rarr; Knowledge Base.
								</p>
							{/if}
						{/if}
					</div>
				{:else}
					<div class="collections-list" role="list">
						{#each corpusStore.orgCorpora as corpus (corpus.id)}
							<div
								class="collection-card"
								class:collection-card-disabled={!corpus.enabled}
								role="listitem"
							>
								<div class="collection-card-body">
									<div class="collection-card-header">
										<a
											href={resolve('/(app)/collections/[id]', { id: corpus.id })}
											class="collection-card-name"
											onclick={(e) => {
												e.preventDefault();
												goto(`/collections/${corpus.id}`);
											}}
										>
											{corpus.name}
										</a>
										<span class="collection-scope-badge scope-shared">
											{scopeLabel(corpus.scope)}
										</span>
									</div>
									{#if corpus.description}
										<p class="collection-card-description">{corpus.description}</p>
									{/if}
									<div class="collection-card-meta">
										<span
											class="collection-card-status"
											class:status-enabled={corpus.enabled}
											class:status-disabled={!corpus.enabled}
										>
											{corpus.enabled ? 'Enabled' : 'Disabled'}
										</span>
										<span class="collection-card-file-count">
											{corpus.fileCount}
											{corpus.fileCount === 1 ? 'file' : 'files'}
										</span>
										<span class="collection-card-size">
											{formatFileSize(corpus.totalSizeBytes)}
										</span>
										<span class="collection-card-updated">
											{formatUpdated(corpus.updatedAt)}
										</span>
									</div>
								</div>
								{#if isAdmin}
									<div class="collection-card-actions">
										<button
											type="button"
											class="collection-toggle"
											class:collection-toggle-on={corpus.enabled}
											onclick={() => handleToggleEnabled(corpus)}
											aria-label="{corpus.enabled ? 'Disable' : 'Enable'} collection"
											title="{corpus.enabled ? 'Disable' : 'Enable'} collection"
										>
											<span class="collection-toggle-track">
												<span class="collection-toggle-thumb"></span>
											</span>
										</button>
										<button
											type="button"
											class="collection-card-action"
											onclick={() => openEditForm(corpus)}
											aria-label="Edit collection"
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
											class="collection-card-action collection-card-action-danger"
											onclick={() => handleDeleteRequest(corpus)}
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
								{/if}
							</div>
						{/each}
					</div>

					{#if corpusStore.orgTotalPages > 1}
						<div class="collections-pagination">
							<Button
								variant="ghost"
								size="sm"
								disabled={corpusStore.orgCurrentPage === 0}
								onclick={() => handleOrgPageChange(corpusStore.orgCurrentPage - 1)}
							>
								Previous
							</Button>
							<span class="collections-pagination-info">
								Page {corpusStore.orgCurrentPage + 1} of {corpusStore.orgTotalPages}
							</span>
							<Button
								variant="ghost"
								size="sm"
								disabled={corpusStore.orgCurrentPage >= corpusStore.orgTotalPages - 1}
								onclick={() => handleOrgPageChange(corpusStore.orgCurrentPage + 1)}
							>
								Next
							</Button>
						</div>
					{/if}
				{/if}
			</div>
		{/if}
	{/if}
</div>

<!-- Create/Edit dialog -->
{#if showForm}
	<div
		class="form-backdrop"
		onclick={() => {
			if (!saving) closeForm();
		}}
		role="presentation"
	></div>
	<div
		class="form-dialog"
		role="dialog"
		aria-modal="true"
		aria-labelledby="form-title"
		tabindex="-1"
		onkeydown={(e) => {
			if (e.key === 'Escape' && !saving) closeForm();
		}}
		use:autoFocusDialog
	>
		<h2 id="form-title" class="form-title">
			{editingCorpus ? 'Edit collection' : 'New collection'}
		</h2>
		<form
			onsubmit={(e) => {
				e.preventDefault();
				handleSubmit();
			}}
			class="form-body"
		>
			<div class="form-field">
				<label for="collection-name" class="form-label">Name</label>
				<input
					id="collection-name"
					type="text"
					class="form-input"
					maxlength="120"
					placeholder="Collection name"
					bind:value={formName}
					disabled={saving}
					required
				/>
				<span class="form-char-count">{formName.length} / 120</span>
			</div>
			<div class="form-field">
				<label for="collection-description" class="form-label">Description</label>
				<textarea
					id="collection-description"
					class="form-textarea"
					rows="3"
					maxlength="1000"
					placeholder="Optional description for this collection"
					bind:value={formDescription}
					disabled={saving}></textarea>
				<span class="form-char-count">{formDescription.length} / 1000</span>
			</div>
			<div class="form-actions">
				<Button variant="secondary" size="sm" onclick={closeForm} disabled={saving}>Cancel</Button>
				<Button
					type="submit"
					variant="primary"
					size="sm"
					loading={saving}
					disabled={!formName.trim()}
				>
					{editingCorpus ? 'Save changes' : 'Create'}
				</Button>
			</div>
		</form>
	</div>
{/if}

<ConfirmDialog
	open={deleteTarget !== null}
	title="Delete collection"
	message="Are you sure you want to delete this collection? All associated documents and embeddings will be permanently removed."
	confirmLabel="Delete"
	variant="destructive"
	onconfirm={confirmDelete}
	oncancel={cancelDelete}
/>

<style>
	.collections-page {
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

	.collections-header {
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

	.collections-header-text {
		display: flex;
		align-items: baseline;
		gap: var(--space-3);
		flex: 1;
		min-width: 0;
	}

	.collections-title {
		font-size: var(--font-size-lg);
		font-weight: var(--font-weight-semibold);
		color: var(--color-text-primary);
		margin: 0;
	}

	.collections-header-actions {
		display: flex;
		gap: var(--space-1_5);
		flex-shrink: 0;
	}

	/* Toolbar */
	.collections-toolbar {
		display: flex;
		gap: var(--space-2);
		flex-wrap: wrap;
	}

	.collections-search {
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

	.collections-search:focus-within {
		border-color: var(--color-border-focus);
		box-shadow: 0 0 0 1px var(--color-border-focus);
	}

	.collections-search-icon {
		color: var(--color-text-tertiary);
		flex-shrink: 0;
	}

	.collections-search-input {
		flex: 1;
		background: none;
		border: none;
		outline: none;
		font-size: var(--font-size-sm);
		color: var(--color-text-primary);
	}

	.collections-search-input::placeholder {
		color: var(--color-text-tertiary);
	}

	.collections-search-clear {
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

	.collections-search-clear:hover {
		color: var(--color-text-secondary);
	}

	/* Collection group */
	.collection-group {
		display: flex;
		flex-direction: column;
		gap: var(--space-2);
	}

	.collection-group-header {
		display: flex;
		align-items: center;
		gap: var(--space-2);
		padding-bottom: var(--space-1);
	}

	.collection-group-title {
		font-size: var(--font-size-sm);
		font-weight: var(--font-weight-semibold);
		color: var(--color-text-secondary);
		margin: 0;
		text-transform: uppercase;
		letter-spacing: 0.03em;
	}

	.group-count {
		font-size: var(--font-size-xs);
		color: var(--color-text-tertiary);
		background: var(--color-surface-elevated);
		padding: var(--space-0_5) var(--space-1_5);
		border-radius: var(--radius-full);
		font-weight: var(--font-weight-medium);
	}

	/* Loading / Empty */
	.collections-loading {
		display: flex;
		justify-content: center;
		padding: var(--space-8) 0;
	}

	.collections-empty {
		display: flex;
		flex-direction: column;
		align-items: center;
		gap: var(--space-3);
		padding: var(--space-12) var(--space-4);
		text-align: center;
	}

	.collections-empty p {
		font-size: var(--font-size-sm);
		color: var(--color-text-tertiary);
		margin: 0;
	}

	.collections-empty-group {
		display: flex;
		flex-direction: column;
		align-items: center;
		gap: var(--space-2);
		padding: var(--space-6) var(--space-4);
		text-align: center;
	}

	.collections-empty-group p {
		font-size: var(--font-size-sm);
		color: var(--color-text-tertiary);
		margin: 0;
	}

	.collections-empty-icon {
		color: var(--color-text-disabled);
	}

	.collections-empty-hint {
		max-width: 320px;
		line-height: var(--leading-relaxed);
	}

	/* List */
	.collections-list {
		display: flex;
		flex-direction: column;
		gap: var(--space-2);
	}

	.collection-card {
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

	.collection-card:hover {
		border-color: var(--color-border-default);
	}

	.collection-card-disabled {
		opacity: 0.6;
	}

	.collection-card-body {
		flex: 1;
		min-width: 0;
		display: flex;
		flex-direction: column;
		gap: var(--space-1_5);
	}

	.collection-card-header {
		display: flex;
		align-items: center;
		gap: var(--space-2);
		flex-wrap: wrap;
	}

	.collection-card-name {
		font-size: var(--font-size-sm);
		font-weight: var(--font-weight-medium);
		color: var(--color-text-primary);
		text-decoration: none;
		line-height: var(--line-height-normal);
		overflow: hidden;
		text-overflow: ellipsis;
		white-space: nowrap;
		transition: color var(--duration-fast) var(--ease-out);
	}

	.collection-card-name:hover {
		color: var(--color-accent-base);
	}

	.collection-card-name:focus-visible {
		outline: 2px solid var(--color-border-focus);
		outline-offset: 2px;
		border-radius: var(--radius-sm);
	}

	.collection-scope-badge {
		font-size: var(--font-size-xs);
		padding: var(--space-0_5) var(--space-2);
		border-radius: var(--radius-full);
		font-weight: var(--font-weight-medium);
		line-height: 1;
		white-space: nowrap;
	}

	.scope-personal {
		color: var(--color-accent-emphasis);
		background: var(--color-accent-subtle-bg);
	}

	.scope-shared {
		color: var(--color-feedback-success-fg, #16a34a);
		background: color-mix(in srgb, var(--color-feedback-success-fg, #16a34a) 12%, transparent);
	}

	.scope-project {
		color: var(--color-feedback-warning-fg);
		background: color-mix(in srgb, var(--color-feedback-warning-fg) 12%, transparent);
	}

	.collection-card-description {
		font-size: var(--font-size-sm);
		color: var(--color-text-secondary);
		line-height: var(--leading-relaxed);
		margin: 0;
		display: -webkit-box;
		-webkit-line-clamp: 2;
		-webkit-box-orient: vertical;
		overflow: hidden;
		word-break: break-word;
	}

	.collection-card-meta {
		display: flex;
		align-items: center;
		gap: var(--space-2);
		flex-wrap: wrap;
	}

	.collection-card-status {
		font-size: var(--font-size-xs);
		padding: var(--space-0_5) var(--space-1_5);
		border-radius: var(--radius-sm);
	}

	.status-enabled {
		color: var(--color-feedback-success-fg, #16a34a);
		background: color-mix(in srgb, var(--color-feedback-success-fg, #16a34a) 10%, transparent);
	}

	.status-disabled {
		color: var(--color-text-tertiary);
		background: var(--color-surface-elevated);
	}

	.collection-card-file-count,
	.collection-card-size,
	.collection-card-updated {
		font-size: var(--font-size-xs);
		color: var(--color-text-tertiary);
	}

	.collection-card-meta .collection-card-file-count::before,
	.collection-card-meta .collection-card-size::before,
	.collection-card-meta .collection-card-updated::before {
		content: '\00b7';
		margin-right: var(--space-2);
	}

	/* Card actions */
	.collection-card-actions {
		display: flex;
		flex-direction: column;
		align-items: center;
		gap: var(--space-1);
		flex-shrink: 0;
		opacity: 0;
		transition: opacity var(--duration-fast) var(--ease-out);
	}

	.collection-card:hover .collection-card-actions,
	.collection-card:focus-within .collection-card-actions {
		opacity: 1;
	}

	@media (hover: none) {
		.collection-card-actions {
			opacity: 1;
		}
	}

	/* Toggle switch */
	.collection-toggle {
		display: flex;
		align-items: center;
		justify-content: center;
		background: none;
		border: none;
		padding: var(--space-1);
		cursor: pointer;
	}

	.collection-toggle:focus-visible {
		outline: 2px solid var(--color-border-focus);
		outline-offset: 2px;
		border-radius: var(--radius-sm);
	}

	.collection-toggle-track {
		display: block;
		width: 28px;
		height: 16px;
		border-radius: var(--radius-full);
		background: var(--color-border-default);
		position: relative;
		transition: background-color var(--duration-fast) var(--ease-out);
	}

	.collection-toggle-on .collection-toggle-track {
		background: var(--color-accent-base);
	}

	.collection-toggle-thumb {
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

	.collection-toggle-on .collection-toggle-thumb {
		transform: translateX(12px);
	}

	.collection-card-action {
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

	.collection-card-action:hover {
		color: var(--color-text-primary);
		background: var(--color-state-hover-bg);
	}

	.collection-card-action-danger:hover {
		color: var(--color-feedback-error-fg);
	}

	.collection-card-action:focus-visible {
		outline: 2px solid var(--color-border-focus);
		outline-offset: 1px;
	}

	/* Pagination */
	.collections-pagination {
		display: flex;
		align-items: center;
		justify-content: center;
		gap: var(--space-3);
		padding: var(--space-3) 0;
	}

	.collections-pagination-info {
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

	.form-input::placeholder {
		color: var(--color-text-tertiary);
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
		min-height: 80px;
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

	.form-actions {
		display: flex;
		justify-content: flex-end;
		gap: var(--space-2);
	}

	@media (prefers-reduced-motion: reduce) {
		.back-btn,
		.collection-card,
		.collection-card-actions,
		.collection-card-action,
		.collection-card-name,
		.collection-toggle-track,
		.collection-toggle-thumb,
		.collections-search {
			transition: none;
		}

		.collection-card-actions {
			opacity: 1;
		}
	}
</style>
