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
	import AccessList from '#lib/components/AccessList.svelte';
	import { untrack } from 'svelte';
	import { goto } from '$app/navigation';
	import { page } from '$app/state';
	import { toast } from 'svelte-sonner';
	import { corpusStore } from '#lib/corpus/store.svelte.ts';
	import { SCOPE_LABELS, STATUS_LABELS } from '#lib/corpus/types.ts';
	import type { CorpusFile, FileIngestionDetail, FileIngestionStatus } from '#lib/corpus/types.ts';
	import { formatTimestamp } from '#lib/utils/time.ts';
	import { displaySettingsStore } from '#lib/stores/displaySettings.svelte.ts';
	import Spinner from '#lib/components/Spinner.svelte';
	import Button from '#lib/components/Button.svelte';
	import ConfirmDialog from '#lib/components/ConfirmDialog.svelte';
	import DropZone from '#lib/components/DropZone.svelte';
	import SemanticSearchBar from '#lib/components/SemanticSearchBar.svelte';
	import DocumentPreviewModal from '#lib/components/DocumentPreviewModal.svelte';
	import ChunkVisualization from '#lib/components/ChunkVisualization.svelte';
	import { authService } from '#lib/auth/service.svelte.ts';
	import { downloadFile } from '#lib/api/client.ts';

	const corpusId: string = $derived(page.params.id ?? '');

	const isAdmin = $derived(
		authService.user?.role === 'ADMIN' || authService.user?.role === 'SYSTEM_ADMIN'
	);
	const isReadOnly = $derived(corpusStore.currentCorpus?.scope === 'TENANT_SHARED' && !isAdmin);

	// Edit dialog state
	let showEditDialog = $state(false);
	let editName = $state('');
	let editDescription = $state('');
	let isSavingEdit = $state(false);

	// Delete confirmation state
	let showDeleteConfirm = $state(false);
	let isDeleting = $state(false);

	// Reingest state
	let isReingesting = $state(false);

	// File delete state
	let showDeleteFileConfirm = $state(false);
	let deletingFileId: string | null = $state(null);
	let isDeletingFile = $state(false);

	// File search state
	let fileSearchInput = $state('');

	// Preview state
	let showPreview = $state(false);

	// File detail state
	let selectedFileId: string | null = $state(null);
	let fileDetail: FileIngestionDetail | null = $state(null);
	let isLoadingDetail = $state(false);

	function autoFocusDialog(node: HTMLElement) {
		const input = node.querySelector<HTMLInputElement>('input, textarea, select');
		if (input) {
			input.focus();
		} else {
			node.focus();
		}
	}

	$effect(() => {
		const id = corpusId;
		if (id) untrack(() => void corpusStore.loadCorpusFiles(id));
		selectedFileId = null;
		fileDetail = null;
		return () => {
			corpusStore.closeCollection();
			corpusStore.clearSearch();
			corpusStore.clearChunks();
		};
	});

	const selectedStatus = $derived(
		corpusStore.corpusFiles.find((f) => f.id === selectedFileId)?.ingestionStatus
	);
	$effect(() => {
		const id = corpusId;
		const file = selectedFileId;
		if (!file || !selectedStatus) return;
		let active = true;
		isLoadingDetail = true;
		void corpusStore.getFileStatus(id, file).then((detail) => {
			if (active) {
				fileDetail = detail;
				isLoadingDetail = false;
			}
		});
		return () => {
			active = false;
		};
	});

	function formatFileSize(bytes: number): string {
		if (bytes < 1024) return `${bytes} B`;
		if (bytes < 1024 * 1024) return `${(bytes / 1024).toFixed(1)} KB`;
		if (bytes < 1024 * 1024 * 1024) return `${(bytes / (1024 * 1024)).toFixed(1)} MB`;
		return `${(bytes / (1024 * 1024 * 1024)).toFixed(1)} GB`;
	}

	function statusColorClass(status: FileIngestionStatus): string {
		switch (status) {
			case 'UPLOADED':
				return 'status-uploaded';
			case 'PARTIALLY_INDEXED':
			case 'PROCESSING':
				return 'status-processing';
			case 'INDEXED':
				return 'status-indexed';
			case 'FAILED':
				return 'status-failed';
			default:
				return 'status-uploaded';
		}
	}

	async function handleReingest(fileId: string) {
		if (!corpusId || isReingesting) return;
		isReingesting = true;
		try {
			const success = await corpusStore.reingestFile(corpusId, fileId);
			if (success) {
				toast.success('Re-ingestion started');
			} else {
				toast.error('Failed to start re-ingestion');
			}
		} finally {
			isReingesting = false;
		}
	}

	function requestDeleteFile(fileId: string) {
		deletingFileId = fileId;
		showDeleteFileConfirm = true;
	}

	async function confirmDeleteFile() {
		if (!corpusId || !deletingFileId || isDeletingFile) return;
		isDeletingFile = true;
		try {
			const success = await corpusStore.deleteFile(corpusId, deletingFileId);
			if (success) {
				toast.success('File deleted');
				if (selectedFileId === deletingFileId) {
					selectedFileId = null;
					fileDetail = null;
				}
			} else {
				toast.error('Failed to delete file');
			}
		} finally {
			isDeletingFile = false;
			showDeleteFileConfirm = false;
			deletingFileId = null;
		}
	}

	function handleFileSearchInput(e: Event) {
		const input = e.target as HTMLInputElement;
		fileSearchInput = input.value;
		corpusStore.setFileSearch(fileSearchInput);
	}

	function clearFileSearch() {
		fileSearchInput = '';
		corpusStore.setFileSearch('');
	}

	function handlePreviewFile(file: CorpusFile) {
		corpusStore.openPreview(corpusId, file);
		showPreview = true;
	}

	function handleClosePreview() {
		showPreview = false;
		corpusStore.closePreview();
	}

	function handleDownloadFile(file: CorpusFile) {
		downloadFile(file.id, file.originalFilename);
	}

	function openEditDialog() {
		if (!corpusStore.currentCorpus) return;
		editName = corpusStore.currentCorpus.name;
		editDescription = corpusStore.currentCorpus.description ?? '';
		showEditDialog = true;
	}

	function closeEditDialog() {
		showEditDialog = false;
		editName = '';
		editDescription = '';
	}

	async function handleEditSubmit() {
		if (!editName.trim() || !corpusId || isSavingEdit) return;
		isSavingEdit = true;
		try {
			const result = await corpusStore.updateCorpus(corpusId, {
				name: editName.trim(),
				description: editDescription.trim() || undefined
			});
			if (result) {
				toast.success('Collection updated');
				closeEditDialog();
			} else {
				toast.error('Failed to update collection');
			}
		} catch {
			toast.error('Failed to update collection');
		} finally {
			isSavingEdit = false;
		}
	}

	async function handleToggleEnabled() {
		if (!corpusStore.currentCorpus || !corpusId) return;
		const newEnabled = !corpusStore.currentCorpus.enabled;
		const success = await corpusStore.toggleEnabled(corpusId, newEnabled);
		if (success) {
			toast.success(newEnabled ? 'Collection enabled' : 'Collection disabled');
		} else {
			toast.error('Failed to update collection status');
		}
	}

	async function confirmDelete() {
		if (!corpusId || isDeleting) return;
		isDeleting = true;
		try {
			const success = await corpusStore.deleteCorpus(corpusId);
			if (success) {
				toast.success('Collection deleted');
				goto('/collections');
			} else {
				toast.error('Failed to delete collection');
			}
		} finally {
			isDeleting = false;
			showDeleteConfirm = false;
		}
	}

	function handleFileClick(file: CorpusFile) {
		selectedFileId = selectedFileId === file.id ? null : file.id;
		fileDetail = null;
	}

	function handleFilePageChange(newPage: number) {
		if (corpusId) {
			corpusStore.loadCorpusFiles(corpusId, newPage);
			selectedFileId = null;
			fileDetail = null;
		}
	}
</script>

<div class="collection-page">
	<div class="collection-header">
		<button
			type="button"
			class="back-btn"
			onclick={() => goto('/collections')}
			aria-label="Back to collections"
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
		{#if corpusStore.currentCorpus}
			<div class="collection-header-text">
				<h1 class="collection-title" title={corpusStore.currentCorpus.name}>
					{corpusStore.currentCorpus.name}
				</h1>
				<span class="scope-badge">
					{SCOPE_LABELS[corpusStore.currentCorpus.scope]}
				</span>
			</div>
			{#if !isReadOnly}
				<div class="collection-header-actions">
					<button
						type="button"
						class="toggle-btn"
						class:toggle-enabled={corpusStore.currentCorpus.enabled}
						onclick={handleToggleEnabled}
						aria-label={corpusStore.currentCorpus.enabled
							? 'Disable collection'
							: 'Enable collection'}
						title={corpusStore.currentCorpus.enabled ? 'Enabled' : 'Disabled'}
					>
						<span class="toggle-track">
							<span class="toggle-thumb"></span>
						</span>
					</button>
					<Button variant="ghost" size="sm" onclick={openEditDialog}>Edit</Button>
					<Button variant="destructive" size="sm" onclick={() => (showDeleteConfirm = true)}>
						Delete
					</Button>
				</div>
			{/if}
		{:else if !corpusStore.isLoading}
			<div class="collection-header-text">
				<h1 class="collection-title">Collection</h1>
			</div>
		{/if}
	</div>

	{#if corpusStore.currentCorpus?.id === corpusId && corpusStore.currentCorpus?.scope === 'USER_PRIVATE' && corpusStore.currentCorpus.ownerId === authService.user?.id}
		{#key corpusId}<AccessList collection={corpusId} />{/key}
	{/if}
	{#if corpusStore.isLoading && !corpusStore.currentCorpus}
		<div class="collection-loading">
			<Spinner size="md" />
		</div>
	{:else if corpusStore.error && !corpusStore.currentCorpus}
		<div class="collection-empty">
			<p>{corpusStore.error}</p>
			<Button
				variant="secondary"
				size="sm"
				onclick={() => {
					corpusStore.loadCorpusFiles(corpusId);
				}}
			>
				Retry
			</Button>
		</div>
	{:else if corpusStore.currentCorpus}
		{#if isReadOnly}
			<div class="readonly-notice" role="status">
				This is an organization collection. You can view and search files but cannot modify.
			</div>
		{/if}

		{#if corpusStore.currentCorpus.description}
			<div class="collection-description">
				<p>{corpusStore.currentCorpus.description}</p>
			</div>
		{/if}

		<div class="collection-stats">
			<div class="stat-item">
				<span class="stat-value">{corpusStore.currentCorpus.fileCount}</span>
				<span class="stat-label"
					>{corpusStore.currentCorpus.fileCount === 1 ? 'file' : 'files'}</span
				>
			</div>
			<div class="stat-item">
				<span class="stat-value">{formatFileSize(corpusStore.currentCorpus.totalSizeBytes)}</span>
				<span class="stat-label">total size</span>
			</div>
			<div class="stat-item">
				<span class="stat-value">{corpusStore.currentCorpus.chunkCount.toLocaleString()}</span>
				<span class="stat-label"
					>{corpusStore.currentCorpus.chunkCount === 1 ? 'chunk' : 'chunks'}</span
				>
			</div>
		</div>

		{#if corpusStore.currentCorpus?.enabled}
			<SemanticSearchBar {corpusId} />
		{/if}

		{#if !isReadOnly}
			<DropZone
				disabled={!corpusStore.currentCorpus?.enabled}
				uploading={corpusStore.uploads.length > 0 &&
					corpusStore.uploads.every((u) => u.state === 'uploading')}
				ondrop={(files) => corpusStore.uploadFiles(corpusId, files)}
			/>
		{/if}

		{#if corpusStore.uploads.length > 0}
			<div class="upload-list">
				{#each corpusStore.uploads as upload (upload.localId)}
					<div class="upload-entry" class:upload-failed={upload.state === 'failed'}>
						<span class="upload-filename">{upload.filename}</span>
						{#if upload.state === 'uploading'}
							<div class="upload-progress-track">
								<div class="upload-progress-fill" style="width:{upload.progress}%"></div>
							</div>
						{:else if upload.state === 'failed'}
							<span class="upload-error">{upload.error}</span>
							<Button
								variant="ghost"
								size="sm"
								onclick={() => corpusStore.retryUpload(corpusId, upload.localId)}>Retry</Button
							>
						{/if}
						<button
							type="button"
							class="upload-cancel"
							onclick={() => corpusStore.cancelUpload(upload.localId)}
							aria-label="Cancel upload">&times;</button
						>
					</div>
				{/each}
			</div>
		{/if}

		<div class="file-toolbar">
			{#if corpusStore.fileTotalElements > 0}
				<span class="file-count">
					{corpusStore.fileTotalElements} file{corpusStore.fileTotalElements === 1
						? ''
						: 's'}{#if fileSearchInput}&ensp;({corpusStore.filteredCorpusFiles.length} matching){/if}
				</span>
			{/if}
			<div class="file-search">
				<svg
					class="file-search-icon"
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
					class="file-search-input"
					type="text"
					placeholder="Filter files..."
					value={fileSearchInput}
					oninput={handleFileSearchInput}
					aria-label="Filter files by name"
				/>
				{#if fileSearchInput}
					<button
						type="button"
						class="file-search-clear"
						onclick={clearFileSearch}
						aria-label="Clear filter">&times;</button
					>
				{/if}
			</div>
		</div>

		{#if corpusStore.isLoadingFiles}
			<div class="collection-loading">
				<Spinner size="md" />
			</div>
		{:else if corpusStore.filteredCorpusFiles.length === 0}
			<div class="collection-empty">
				<svg
					class="collection-empty-icon"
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
					<path d="M14 2H6a2 2 0 0 0-2 2v16a2 2 0 0 0 2 2h12a2 2 0 0 0 2-2V8z" />
					<polyline points="14 2 14 8 20 8" />
					<line x1="12" y1="18" x2="12" y2="12" />
					<line x1="9" y1="15" x2="15" y2="15" />
				</svg>
				<p>No files in this collection yet</p>
				<p class="collection-empty-hint">Upload files to get started.</p>
			</div>
		{:else}
			<div class="file-list">
				{#each corpusStore.filteredCorpusFiles as file (file.id)}
					<button
						type="button"
						class="file-card"
						class:file-card-expanded={selectedFileId === file.id}
						onclick={() => handleFileClick(file)}
						aria-expanded={selectedFileId === file.id}
						aria-label="View details for {file.originalFilename}"
						data-file-id={file.id}
					>
						<div class="file-card-main">
							<div class="file-card-info">
								<span class="file-name">{file.originalFilename}</span>
								<div class="file-meta">
									<span class="file-size">{formatFileSize(file.fileSize)}</span>
									<span class="file-meta-sep" aria-hidden="true">&middot;</span>
									<span class="file-type">{file.contentType}</span>
									<span class="file-meta-sep" aria-hidden="true">&middot;</span>
									<time class="file-date" datetime={file.createdAt}>
										{formatTimestamp(file.createdAt, displaySettingsStore.timestampFormat)}
									</time>
								</div>
							</div>
							<span class="file-status {statusColorClass(file.ingestionStatus)}">
								{STATUS_LABELS[file.ingestionStatus]}
							</span>
						</div>
						{#if selectedFileId === file.id}
							<div class="file-detail">
								{#if isLoadingDetail}
									<div class="file-detail-loading">
										<Spinner size="sm" />
									</div>
								{:else if fileDetail}
									<div class="file-detail-grid">
										<div class="file-detail-row">
											<span class="file-detail-label">Parse status</span>
											<span class="file-detail-value">
												{fileDetail.parseStatus ?? 'N/A'}
											</span>
										</div>
										{#if fileDetail.parseError}
											<div class="file-detail-row file-detail-error">
												<span class="file-detail-label">Parse error</span>
												<span class="file-detail-value">{fileDetail.parseError}</span>
											</div>
										{/if}
										<div class="file-detail-row">
											<span class="file-detail-label">Ingest status</span>
											<span class="file-detail-value">
												{fileDetail.ingestStatus ?? 'N/A'}
											</span>
										</div>
										{#if fileDetail.ingestError}
											<div class="file-detail-row file-detail-error">
												<span class="file-detail-label">Ingest error</span>
												<span class="file-detail-value">{fileDetail.ingestError}</span>
											</div>
										{/if}
										<div class="file-detail-header-actions">
											<Button variant="ghost" size="sm" onclick={() => handlePreviewFile(file)}
												>Preview</Button
											>
											<Button variant="ghost" size="sm" onclick={() => handleDownloadFile(file)}
												>Download</Button
											>
											{#if !isReadOnly}
												<Button
													variant="ghost"
													size="sm"
													onclick={() => requestDeleteFile(file.id)}
													loading={isDeletingFile && deletingFileId === file.id}
												>
													Delete
												</Button>
											{/if}
										</div>
										{#if file.ingestionStatus === 'FAILED' && !isReadOnly}
											<div class="file-detail-actions">
												<Button
													variant="primary"
													size="sm"
													onclick={() => handleReingest(file.id)}
													loading={isReingesting}
												>
													Retry ingestion
												</Button>
											</div>
										{/if}
									</div>
									<ChunkVisualization
										{corpusId}
										fileId={file.id}
										ingestionStatus={file.ingestionStatus}
									/>
								{:else}
									<p class="file-detail-empty">Unable to load file details.</p>
								{/if}
							</div>
						{/if}
					</button>
				{/each}
			</div>

			{#if corpusStore.fileTotalPages > 1}
				<div class="collection-pagination">
					<Button
						variant="ghost"
						size="sm"
						disabled={corpusStore.fileCurrentPage === 0}
						onclick={() => handleFilePageChange(corpusStore.fileCurrentPage - 1)}
					>
						Previous
					</Button>
					<span class="collection-pagination-info">
						Page {corpusStore.fileCurrentPage + 1} of {corpusStore.fileTotalPages}
					</span>
					<Button
						variant="ghost"
						size="sm"
						disabled={corpusStore.fileCurrentPage >= corpusStore.fileTotalPages - 1}
						onclick={() => handleFilePageChange(corpusStore.fileCurrentPage + 1)}
					>
						Next
					</Button>
				</div>
			{/if}
		{/if}
	{/if}
</div>

<!-- Edit dialog -->
{#if showEditDialog}
	<div
		class="form-backdrop"
		onclick={() => {
			if (!isSavingEdit) closeEditDialog();
		}}
		role="presentation"
	></div>
	<div
		class="form-dialog"
		role="dialog"
		aria-modal="true"
		aria-labelledby="edit-title"
		tabindex="-1"
		onkeydown={(e) => {
			if (e.key === 'Escape' && !isSavingEdit) closeEditDialog();
		}}
		use:autoFocusDialog
	>
		<h2 id="edit-title" class="form-title">Edit collection</h2>
		<form
			onsubmit={(e) => {
				e.preventDefault();
				handleEditSubmit();
			}}
			class="form-body"
		>
			<div class="form-field">
				<label for="edit-name" class="form-label">Name</label>
				<input
					id="edit-name"
					type="text"
					class="form-input"
					required
					maxlength="120"
					placeholder="Collection name"
					bind:value={editName}
					disabled={isSavingEdit}
				/>
				<span class="form-char-count">{editName.length} / 120</span>
			</div>
			<div class="form-field">
				<label for="edit-description" class="form-label">Description</label>
				<textarea
					id="edit-description"
					class="form-textarea"
					rows="3"
					maxlength="1000"
					placeholder="Optional description"
					bind:value={editDescription}
					disabled={isSavingEdit}></textarea>
				<span class="form-char-count">{editDescription.length} / 1000</span>
			</div>
			<div class="form-actions">
				<Button variant="secondary" size="sm" onclick={closeEditDialog} disabled={isSavingEdit}>
					Cancel
				</Button>
				<Button
					type="submit"
					variant="primary"
					size="sm"
					loading={isSavingEdit}
					disabled={!editName.trim()}
				>
					Save changes
				</Button>
			</div>
		</form>
	</div>
{/if}

<ConfirmDialog
	open={showDeleteConfirm}
	title="Delete collection"
	message="This collection and all its files will be permanently deleted. This action cannot be undone."
	confirmLabel="Delete"
	variant="destructive"
	onconfirm={confirmDelete}
	oncancel={() => (showDeleteConfirm = false)}
/>

<ConfirmDialog
	open={showDeleteFileConfirm}
	title="Delete file"
	message="This file and all its indexed chunks will be permanently removed from the collection. This action cannot be undone."
	confirmLabel="Delete"
	variant="destructive"
	onconfirm={confirmDeleteFile}
	oncancel={() => {
		showDeleteFileConfirm = false;
		deletingFileId = null;
	}}
/>

<DocumentPreviewModal open={showPreview} onclose={handleClosePreview} />

<style>
	.collection-page {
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

	.collection-header {
		flex-wrap: wrap;
		display: flex;
		align-items: center;
		gap: var(--space-3);
		padding-top: var(--space-2);
	}

	.readonly-notice {
		font-size: var(--font-size-sm);
		color: var(--color-text-secondary);
		background: var(--color-surface-elevated);
		border: 1px solid var(--color-border-subtle);
		border-radius: var(--radius-md);
		padding: var(--space-2_5) var(--space-3);
		line-height: var(--leading-relaxed);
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

	.collection-header-text {
		display: flex;
		align-items: baseline;
		gap: var(--space-3);
		flex: 1 1 14rem;
		min-width: 0;
	}

	.collection-title {
		font-size: var(--font-size-lg);
		font-weight: var(--font-weight-semibold);
		color: var(--color-text-primary);
		margin: 0;
		overflow: hidden;
		text-overflow: ellipsis;
		white-space: nowrap;
	}

	.scope-badge {
		font-size: var(--font-size-xs);
		color: var(--color-text-tertiary);
		background: var(--color-surface-elevated);
		padding: var(--space-0_5) var(--space-2);
		border-radius: var(--radius-full);
		border: 1px solid var(--color-border-subtle);
		white-space: nowrap;
		flex-shrink: 0;
	}

	.collection-header-actions {
		margin-inline-start: auto;
		display: flex;
		align-items: center;
		gap: var(--space-1_5);
		flex-shrink: 0;
	}

	/* Toggle switch */
	.toggle-btn {
		display: flex;
		align-items: center;
		background: none;
		border: none;
		cursor: pointer;
		padding: var(--space-1);
	}

	.toggle-btn:focus-visible {
		outline: 2px solid var(--color-border-focus);
		outline-offset: 2px;
		border-radius: var(--radius-sm);
	}

	.toggle-track {
		position: relative;
		display: inline-block;
		width: 36px;
		height: 20px;
		background: var(--color-border-default);
		border-radius: var(--radius-full);
		transition: background-color var(--duration-fast) var(--ease-out);
	}

	.toggle-enabled .toggle-track {
		background: var(--color-accent-base);
	}

	.toggle-thumb {
		position: absolute;
		top: 2px;
		left: 2px;
		width: 16px;
		height: 16px;
		background: var(--color-surface-elevated);
		border-radius: var(--radius-full);
		transition: transform var(--duration-fast) var(--ease-out);
		box-shadow: var(--shadow-sm);
	}

	.toggle-enabled .toggle-thumb {
		transform: translateX(16px);
	}

	/* Description */
	.collection-description {
		padding: var(--space-3) var(--space-4);
		background: var(--color-surface);
		border: 1px solid var(--color-border-subtle);
		border-radius: var(--radius-lg);
	}

	.collection-description p {
		font-size: var(--font-size-sm);
		color: var(--color-text-secondary);
		line-height: var(--leading-relaxed);
		margin: 0;
	}

	/* Stats row */
	.collection-stats {
		display: flex;
		gap: var(--space-4);
		padding: var(--space-2) var(--space-4);
	}

	.stat-item {
		display: flex;
		align-items: baseline;
		gap: var(--space-1);
	}

	.stat-value {
		font-size: var(--font-size-sm);
		font-weight: var(--font-weight-semibold);
		color: var(--color-text-primary);
	}

	.stat-label {
		font-size: var(--font-size-xs);
		color: var(--color-text-tertiary);
	}

	/* Upload progress list */
	.upload-list {
		display: flex;
		flex-direction: column;
		gap: var(--space-1_5);
	}

	.upload-entry {
		display: flex;
		align-items: center;
		gap: var(--space-2);
		padding: var(--space-2) var(--space-3);
		background: var(--color-surface);
		border: 1px solid var(--color-border-subtle);
		border-radius: var(--radius-md);
		font-size: var(--font-size-sm);
	}

	.upload-failed {
		border-color: var(--color-feedback-error-fg);
	}

	.upload-filename {
		flex: 1;
		min-width: 0;
		overflow: hidden;
		text-overflow: ellipsis;
		white-space: nowrap;
		color: var(--color-text-primary);
		font-size: var(--font-size-xs);
	}

	.upload-progress-track {
		flex: 1;
		min-width: 80px;
		max-width: 200px;
		height: 6px;
		background: var(--color-border-subtle);
		border-radius: var(--radius-full);
		overflow: hidden;
	}

	.upload-progress-fill {
		height: 100%;
		background: var(--color-accent-base);
		border-radius: var(--radius-full);
		transition: width var(--duration-fast) var(--ease-out);
	}

	.upload-error {
		font-size: var(--font-size-xs);
		color: var(--color-feedback-error-fg);
		flex: 1;
		min-width: 0;
		overflow: hidden;
		text-overflow: ellipsis;
		white-space: nowrap;
	}

	.upload-cancel {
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

	.upload-cancel:hover {
		color: var(--color-text-primary);
		background: var(--color-state-hover-bg);
	}

	/* File toolbar */
	.file-toolbar {
		display: flex;
		align-items: center;
		justify-content: space-between;
		gap: var(--space-3);
	}

	.file-count {
		font-size: var(--font-size-xs);
		color: var(--color-text-tertiary);
		white-space: nowrap;
	}

	.file-search {
		display: flex;
		align-items: center;
		gap: var(--space-1_5);
		flex: 1;
		max-width: 260px;
		padding: var(--space-1_5) var(--space-2_5);
		border: 1px solid var(--color-border-default);
		border-radius: var(--radius-md);
		background: var(--color-surface-elevated);
	}

	.file-search:focus-within {
		border-color: var(--color-border-focus);
		box-shadow: 0 0 0 1px var(--color-border-focus);
	}

	.file-search-icon {
		color: var(--color-text-tertiary);
		flex-shrink: 0;
	}

	.file-search-input {
		flex: 1;
		border: none;
		background: none;
		font-size: var(--font-size-xs);
		color: var(--color-text-primary);
		outline: none;
		min-width: 0;
	}

	.file-search-input::placeholder {
		color: var(--color-text-disabled);
	}

	.file-search-clear {
		display: flex;
		align-items: center;
		justify-content: center;
		width: var(--space-5);
		height: var(--space-5);
		border: none;
		background: none;
		color: var(--color-text-tertiary);
		cursor: pointer;
		font-size: var(--font-size-sm);
		flex-shrink: 0;
		border-radius: var(--radius-sm);
	}

	.file-search-clear:hover {
		color: var(--color-text-primary);
	}

	/* File detail actions */
	.file-detail-header-actions {
		display: flex;
		gap: var(--space-1_5);
		padding-top: var(--space-2);
	}

	.file-detail-actions {
		padding-top: var(--space-2);
	}

	/* Loading / Empty */
	.collection-loading {
		display: flex;
		justify-content: center;
		padding: var(--space-12) 0;
	}

	.collection-empty {
		display: flex;
		flex-direction: column;
		align-items: center;
		gap: var(--space-3);
		padding: var(--space-12) var(--space-4);
		text-align: center;
	}

	.collection-empty p {
		font-size: var(--font-size-sm);
		color: var(--color-text-tertiary);
		margin: 0;
	}

	.collection-empty-icon {
		color: var(--color-text-disabled);
	}

	.collection-empty-hint {
		max-width: 320px;
		line-height: var(--leading-relaxed);
	}

	/* File list */
	.file-list {
		display: flex;
		flex-direction: column;
		gap: var(--space-2);
	}

	.file-card {
		display: flex;
		flex-direction: column;
		width: 100%;
		text-align: left;
		padding: var(--space-3) var(--space-4);
		background: var(--color-surface);
		border: 1px solid var(--color-border-subtle);
		border-radius: var(--radius-md);
		cursor: pointer;
		transition:
			border-color var(--duration-fast) var(--ease-out),
			background-color var(--duration-fast) var(--ease-out);
		font-family: inherit;
		font-size: inherit;
	}

	.file-card:hover {
		border-color: var(--color-border-default);
	}

	.file-card:focus-visible {
		outline: 2px solid var(--color-border-focus);
		outline-offset: 2px;
	}

	.file-card-expanded,
	.file-card-expanded:hover {
		border-color: var(--color-accent-base);
		background: var(--color-accent-subtle-bg);
	}

	.file-card-main {
		display: flex;
		align-items: center;
		justify-content: space-between;
		gap: var(--space-3);
	}

	.file-card-info {
		flex: 1;
		min-width: 0;
		display: flex;
		flex-direction: column;
		gap: var(--space-1);
	}

	.file-name {
		font-size: var(--font-size-sm);
		font-weight: var(--font-weight-medium);
		color: var(--color-text-primary);
		overflow: hidden;
		text-overflow: ellipsis;
		white-space: nowrap;
	}

	.file-meta {
		display: flex;
		align-items: center;
		gap: var(--space-1_5);
		flex-wrap: wrap;
	}

	.file-size,
	.file-type,
	.file-date {
		font-size: var(--font-size-xs);
		color: var(--color-text-tertiary);
	}

	.file-meta-sep {
		font-size: var(--font-size-xs);
		color: var(--color-text-disabled);
	}

	/* Status badges */
	.file-status {
		font-size: var(--font-size-xs);
		font-weight: var(--font-weight-medium);
		padding: var(--space-0_5) var(--space-2);
		border-radius: var(--radius-full);
		white-space: nowrap;
		flex-shrink: 0;
	}

	.status-uploaded {
		color: var(--color-text-secondary);
		background: var(--color-surface-elevated);
		border: 1px solid var(--color-border-subtle);
	}

	.status-processing {
		color: var(--color-accent-emphasis);
		background: var(--color-accent-subtle-bg);
		animation: pulse-subtle 2s ease-in-out infinite;
	}

	.status-indexed {
		color: var(--color-feedback-success-fg);
		background: color-mix(in srgb, var(--color-feedback-success-fg) 12%, transparent);
	}

	.status-failed {
		color: var(--color-feedback-error-fg);
		background: color-mix(in srgb, var(--color-feedback-error-fg) 12%, transparent);
	}

	@keyframes pulse-subtle {
		0%,
		100% {
			opacity: 1;
		}
		50% {
			opacity: 0.7;
		}
	}

	/* File detail panel */
	.file-detail {
		margin-top: var(--space-3);
		padding-top: var(--space-3);
		border-top: 1px solid var(--color-border-subtle);
	}

	.file-detail-loading {
		display: flex;
		justify-content: center;
		padding: var(--space-2) 0;
	}

	.file-detail-grid {
		display: flex;
		flex-direction: column;
		gap: var(--space-2);
	}

	.file-detail-row {
		display: flex;
		align-items: flex-start;
		gap: var(--space-3);
	}

	.file-detail-label {
		font-size: var(--font-size-xs);
		font-weight: var(--font-weight-medium);
		color: var(--color-text-tertiary);
		min-width: 90px;
		flex-shrink: 0;
	}

	.file-detail-value {
		font-size: var(--font-size-xs);
		color: var(--color-text-primary);
		word-break: break-word;
	}

	.file-detail-error .file-detail-value {
		color: var(--color-feedback-error-fg);
	}

	.file-detail-empty {
		font-size: var(--font-size-xs);
		color: var(--color-text-tertiary);
		margin: 0;
	}

	/* Pagination */
	.collection-pagination {
		display: flex;
		align-items: center;
		justify-content: center;
		gap: var(--space-3);
		padding: var(--space-3) 0;
	}

	.collection-pagination-info {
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
		.file-card,
		.toggle-track,
		.toggle-thumb,
		.upload-progress-fill {
			transition: none;
		}

		.status-processing {
			animation: none;
		}
	}
</style>
