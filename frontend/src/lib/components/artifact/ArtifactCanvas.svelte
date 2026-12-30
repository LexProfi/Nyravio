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
	import { fade } from 'svelte/transition';
	import { prefersReducedMotion } from 'svelte/motion';
	import { detectEntryPoint } from '#lib/artifact/file-tree-utils.ts';
	import { chatStore } from '#lib/chat/store.svelte.ts';
	const artifactStore = $derived(chatStore.artifacts);
	import type { ArtifactSummary, StreamingArtifact } from '#lib/artifact/store.svelte.ts';
	import { composerBridge } from '#lib/artifact/composer-bridge.svelte.ts';
	import { shortcutStore } from '#lib/shortcuts/registry.svelte.ts';
	import ArtifactTabBar from './ArtifactTabBar.svelte';
	import GenerationMask from '../GenerationMask.svelte';
	import CodeArtifactRenderer from './CodeArtifactRenderer.svelte';
	import MarkdownArtifactRenderer from './MarkdownArtifactRenderer.svelte';
	import DataTableRenderer from './DataTableRenderer.svelte';
	import ImageArtifactRenderer from './ImageArtifactRenderer.svelte';
	import DiagramArtifactRenderer from './DiagramArtifactRenderer.svelte';
	import VectorGraphicRenderer from './VectorGraphicRenderer.svelte';
	import ChartArtifactRenderer from './ChartArtifactRenderer.svelte';
	import InteractiveComponentRenderer from './InteractiveComponentRenderer.svelte';
	import SpreadsheetRenderer from './SpreadsheetRenderer.svelte';
	import MultiFileRenderer from './MultiFileRenderer.svelte';
	import DiffViewer from './DiffViewer.svelte';
	import {
		downloadSource,
		artifactPresentation,
		progressiveSource,
		getArtifactTypeLabel,
		artifactPreview,
		MAX_DISPLAY_SIZE
	} from './artifact-format';
	import VersionHistoryPanel from './VersionHistoryPanel.svelte';

	let { threadId, streamActive }: { threadId: string | null; streamActive: boolean } = $props();

	// All artifacts (persisted + streaming) for this thread
	const allArtifacts = $derived(artifactStore.getCurrentThreadArtifacts(threadId));

	// Active artifact entry (may be summary or streaming)
	const activeEntry = $derived.by((): (ArtifactSummary | StreamingArtifact) | null => {
		const id = artifactStore.activeArtifactId;
		if (!id) return allArtifacts.length > 0 ? allArtifacts[allArtifacts.length - 1] : null;
		const item = allArtifacts.find((a) => a.artifactId === id);
		if (!item) return null;
		if ('version' in item) {
			const reference = item.earlierMessages?.find(
				(ref) => ref.version === artifactStore.selectedVersion
			);
			if (reference) return { ...item, ...reference, version: item.version };
		}
		return item;
	});

	// Whether the active entry is currently streaming
	const isStreaming = $derived.by(() => {
		if (!activeEntry) return false;
		return 'isComplete' in activeEntry;
	});

	// Content: streaming content or cached persisted content
	const activeContent = $derived(artifactStore.getActiveArtifactContent());

	// Read only from the active store entry. A copied delta must never be treated
	// as the persisted body while a new revision is being fetched.
	let failedId = $state<string | null>(null);
	$effect(() => {
		const entry = activeEntry;
		failedId = null;
		if (!entry || isStreaming || artifactStore.selectedVersion !== null || activeContent !== null)
			return;
		let cancelled = false;
		void artifactStore.loadArtifactContent(entry.artifactId).then((result) => {
			if (!cancelled && result === null) failedId = entry.artifactId;
		});
		return () => {
			cancelled = true;
		};
	});

	// Multi-file detection
	const activeFiles = $derived(
		artifactStore.selectedVersion === null && !isStreaming
			? artifactStore.getActiveArtifactFiles()
			: null
	);
	const isMultiFile = $derived((activeFiles?.length ?? 0) > 0);

	// Tab bar data
	const tabItems = $derived(
		allArtifacts.map((a) => ({
			artifactId: a.artifactId,
			type: a.type ?? 'unknown',
			title: a.title
		}))
	);

	const canvasMode = $derived(artifactStore.canvasMode);
	const isMinimized = $derived(canvasMode === 'minimized');
	const isMaximized = $derived(canvasMode === 'maximized');

	// Version history state
	const versionPanelOpen = $derived(artifactStore.versionPanelOpen);
	const selectedVersion = $derived(artifactStore.selectedVersion);
	const activeArtifactIdForVersions = $derived(artifactStore.activeArtifactId);
	const versions = $derived(
		activeArtifactIdForVersions ? artifactStore.getVersions(activeArtifactIdForVersions) : []
	);
	const currentVersion = $derived(
		activeEntry && 'version' in activeEntry ? activeEntry.version : 1
	);

	// Diff state
	const isDiffActive = $derived(artifactStore.diffMode !== null);
	const diffViewStyle = $derived(artifactStore.diffMode ?? 'side-by-side');
	const diffBaseVer = $derived(artifactStore.diffBaseVersion);
	const diffCompareVer = $derived(artifactStore.diffCompareVersion);

	// Edit state
	const isEditingActive = $derived(artifactStore.editingArtifactId !== null);
	const editIsDirty = $derived(artifactStore.isDirty);
	const editingArtifactId = $derived(artifactStore.editingArtifactId);

	const diffOldContent = $derived.by(() => {
		const ver = diffBaseVer;
		const artId = activeArtifactIdForVersions;
		if (ver === null || !artId) return null;
		return artifactStore.getVersionContent(artId, ver);
	});

	const diffNewContent = $derived.by(() => {
		const ver = diffCompareVer;
		const artId = activeArtifactIdForVersions;
		if (ver === null || !artId) return null;
		return artifactStore.getVersionContent(artId, ver);
	});

	// Override active content when viewing a historical version — purely derived from store cache
	const versionContent = $derived.by(() => {
		const ver = selectedVersion;
		const artId = activeArtifactIdForVersions;
		if (ver === null || !artId) return null;
		return artifactStore.getVersionContent(artId, ver);
	});

	const isInterrupted = $derived.by(() => {
		if (!activeEntry) return false;
		if (!('isComplete' in activeEntry)) return false;
		return !activeEntry.isComplete && !streamActive;
	});

	const rawEffectiveContent = $derived(
		selectedVersion !== null ? (versionContent ?? '') : (activeContent ?? '')
	);
	const isViewingHistory = $derived(selectedVersion !== null);

	// Artifact type checks
	const revision = $derived(
		selectedVersion !== null && activeEntry
			? artifactStore.getVersion(activeEntry.artifactId, selectedVersion)
			: null
	);
	const metadata = $derived(revision?.type ? revision : activeEntry);
	const activeLanguage = $derived(metadata?.language ?? null);
	const activeType = $derived(
		artifactPresentation(
			metadata?.type ?? null,
			activeLanguage,
			rawEffectiveContent,
			isStreaming && !isViewingHistory
		)
	);
	const activeTitle = $derived(metadata?.title ?? null);
	const isCode = $derived(activeType === 'code');
	const isMarkdown = $derived(
		activeType === 'plain_document' ||
			activeType === 'formatted_document' ||
			activeType === 'rich_document'
	);
	const isDataTable = $derived(activeType === 'data_table');
	const isImage = $derived(activeType === 'image');
	const isDiagram = $derived(activeType === 'diagram');
	const isVectorGraphic = $derived(activeType === 'vector_graphic');
	const isChart = $derived(activeType === 'chart');
	const isInteractiveComponent = $derived(
		activeType === 'interactive_component' || activeType === 'document'
	);
	const isSpreadsheet = $derived(activeType === 'spreadsheet');

	const generating = $derived(isStreaming && !isViewingHistory);
	const maskStream = $derived(
		generating &&
			!isInterrupted &&
			!progressiveSource(metadata?.type ?? null, activeLanguage, rawEffectiveContent)
	);
	const loadError = $derived(
		isViewingHistory ? artifactStore.versionLoadFailed : failedId === activeEntry?.artifactId
	);
	const loading = $derived(
		!loadError &&
			(isViewingHistory ? versionContent === null : !isStreaming && activeContent === null)
	);
	const projectEntry = $derived.by(() => {
		if (
			!activeFiles ||
			(metadata?.type !== 'document' && metadata?.type !== 'interactive_component')
		)
			return null;
		const path = detectEntryPoint(activeFiles);
		return activeFiles.find((file) => file.path.replace(/^\/+/, '') === path) ?? null;
	});
	const webProject = $derived(
		!!projectEntry &&
			artifactPresentation(metadata?.type ?? null, activeLanguage, projectEntry.content) ===
				metadata?.type
	);
	const viewKey = $derived(
		JSON.stringify([activeEntry?.artifactId, selectedVersion ?? currentVersion, generating])
	);
	const webPreview = $derived(
		!generating &&
			!loading &&
			!loadError &&
			(webProject || (!isMultiFile && isInteractiveComponent && !!rawEffectiveContent.trim()))
	);
	let settled = $state(false);
	let sourceRequested = $state(false);
	$effect.pre(() => {
		void viewKey;
		settled = false;
		sourceRequested = false;
	});
	const onsettled = $derived(
		webPreview && !settled
			? () => {
					settled = true;
				}
			: undefined
	);
	const unavailable = $derived(
		!generating &&
			(projectEntry
				? !webProject
				: !isMultiFile &&
					activeType === 'plain_document' &&
					(metadata?.type === 'interactive_component' || /<\/?[a-z!]/i.test(rawEffectiveContent)))
	);

	const isTruncated = $derived(
		(isCode || isMarkdown) && rawEffectiveContent.length > MAX_DISPLAY_SIZE
	);
	let showFullContent = $state(false);

	$effect(() => {
		// Reset full content display when switching artifacts
		void activeArtifactIdForVersions;
		void selectedVersion;
		showFullContent = false;
	});

	const source = $derived(artifactStore.editedContent ?? rawEffectiveContent);
	const effectiveContent = $derived(
		isTruncated && !showFullContent ? artifactPreview(rawEffectiveContent) : rawEffectiveContent
	);
	const showVersionBtn = $derived(
		activeEntry && !('isComplete' in activeEntry) && currentVersion > 1
	);

	function confirmDiscardIfDirty(): boolean {
		if (saving) return false;
		if (!editIsDirty) return true;
		return window.confirm('Discard unsaved changes?');
	}

	function handleTabSelect(artifactId: string) {
		if (!confirmDiscardIfDirty()) return;
		if (
			threadId &&
			activeEntry &&
			'messageId' in activeEntry &&
			activeEntry.messageId &&
			isViewingHistory
		) {
			artifactStore.openMessageArtifact(threadId, activeEntry.messageId, artifactId);
		} else artifactStore.setActiveArtifact(artifactId);
	}

	function handleMinimize() {
		if (!confirmDiscardIfDirty()) return;
		if (isEditingActive) artifactStore.cancelEditing();
		artifactStore.minimizeCanvas();
	}

	function handleMaximize() {
		if (isMaximized) {
			artifactStore.openCanvas();
		} else {
			artifactStore.maximizeCanvas();
		}
	}

	function handleClose() {
		if (!confirmDiscardIfDirty()) return;
		artifactStore.closeCanvas();
	}

	function handleMinimizedItemClick(artifactId: string) {
		handleTabSelect(artifactId);
	}

	function handleToggleVersionPanel() {
		artifactStore.toggleVersionPanel();
	}

	function handleSelectVersion(version: number) {
		if (!activeArtifactIdForVersions) return;
		artifactStore.selectVersion(activeArtifactIdForVersions, version);
	}

	function handleClearVersionSelection() {
		artifactStore.clearSelectedVersion();
	}

	let canvasContent = $state<HTMLDivElement>();
	function initialDiffStyle() {
		return canvasContent &&
			getComputedStyle(canvasContent).getPropertyValue('--initial-diff-view').trim() === 'inline'
			? 'inline'
			: 'side-by-side';
	}

	function handleCompare(baseVersion: number, compareVersion: number) {
		if (!activeArtifactIdForVersions) return;
		artifactStore.startDiff(
			activeArtifactIdForVersions,
			baseVersion,
			compareVersion,
			initialDiffStyle()
		);
	}

	function handleDiffChangeStyle(style: import('#lib/artifact/diff.ts').DiffViewStyle) {
		artifactStore.setDiffViewStyle(style);
	}

	function handleDiffClose() {
		artifactStore.stopDiff();
	}

	function handleStartEdit() {
		if (!activeEntry || isStreaming || isViewingHistory || isEditingActive) return;
		saveFailed = false;
		const content = activeContent ?? '';

		artifactStore.startEditing(activeEntry.artifactId, content, currentVersion);
	}

	function handleEditContentChange(content: string) {
		artifactStore.updateEditedContent(content);
	}

	const saving = $derived(artifactStore.saving);
	let saveFailed = $state(false);

	async function handleSave() {
		if (!editingArtifactId || saving) return;

		const store = artifactStore;
		const success = await store.saveEditedContent(editingArtifactId, currentVersion);
		if (artifactStore !== store) return;
		saveFailed = !success;
	}

	function handleCancelEdit() {
		if (saving) return;
		if (editIsDirty) {
			const confirmed = window.confirm('Discard unsaved changes?');
			if (!confirmed) return;
		}
		artifactStore.cancelEditing();
	}

	const canSendToChat = $derived(activeEntry != null && !isStreaming && !editIsDirty && !saving);

	function handleSendToChat() {
		if (!activeEntry) return;
		const title = activeTitle ?? 'Untitled artifact';
		const version = selectedVersion ?? currentVersion;
		composerBridge.prefill(`[${title} v${version}] `);
	}

	function handleAskToModify() {
		if (!activeEntry) return;
		const title = activeTitle ?? 'Untitled artifact';
		composerBridge.prefill(`Please modify this artifact: ${title}\n\n`);
	}

	function handleExplain() {
		if (!activeEntry) return;
		const title = activeTitle ?? 'Untitled artifact';
		const typeLabel = getArtifactTypeLabel(activeType);
		composerBridge.prefill(`Explain this ${typeLabel}: ${title}\n\n`);
	}

	function handleContinue() {
		if (!activeEntry) return;
		const title = activeTitle ?? 'Untitled artifact';
		composerBridge.prefill(`Continue working on: ${title}\n\n`);
	}

	function handleCopyContent() {
		if (!source) return;
		navigator.clipboard.writeText(source);
	}

	function handleDownloadContent() {
		if (!source || !activeEntry) return;
		downloadSource(
			source,
			activeTitle,
			metadata?.type ?? null,
			activeLanguage,
			isStreaming && !isViewingHistory
		);
	}

	function handleNextArtifact() {
		if (allArtifacts.length < 2) return;
		const currentId = artifactStore.activeArtifactId;
		const idx = allArtifacts.findIndex((a) => a.artifactId === currentId);
		const nextIdx = (idx + 1) % allArtifacts.length;
		handleTabSelect(allArtifacts[nextIdx].artifactId);
	}

	function handlePreviousArtifact() {
		if (allArtifacts.length < 2) return;
		const currentId = artifactStore.activeArtifactId;
		const idx = allArtifacts.findIndex((a) => a.artifactId === currentId);
		const prevIdx = (idx - 1 + allArtifacts.length) % allArtifacts.length;
		handleTabSelect(allArtifacts[prevIdx].artifactId);
	}

	onMount(() => {
		shortcutStore.registerAction('next-artifact', handleNextArtifact);
		shortcutStore.registerAction('previous-artifact', handlePreviousArtifact);
		shortcutStore.registerAction('copy-artifact', handleCopyContent);
		shortcutStore.registerAction('download-artifact', handleDownloadContent);
		shortcutStore.registerAction('toggle-canvas-fullscreen', handleMaximize);
		shortcutStore.registerAction('toggle-diff-view', () => {
			if (!activeArtifactIdForVersions) return;
			artifactStore.toggleDiffView(activeArtifactIdForVersions, initialDiffStyle());
		});

		return () => {
			shortcutStore.unregisterAction('next-artifact');
			shortcutStore.unregisterAction('previous-artifact');
			shortcutStore.unregisterAction('copy-artifact');
			shortcutStore.unregisterAction('download-artifact');
			shortcutStore.unregisterAction('toggle-canvas-fullscreen');
			shortcutStore.unregisterAction('toggle-diff-view');
		};
	});
</script>

<div class="canvas-panel" class:maximized={isMaximized} class:minimized={isMinimized}>
	{#if isMinimized}
		<!-- Minimized strip: just icons -->
		<div class="minimized-strip">
			{#each allArtifacts as artifact (artifact.artifactId)}
				<button
					type="button"
					class="minimized-item"
					class:active={artifact.artifactId === artifactStore.activeArtifactId}
					onclick={() => handleMinimizedItemClick(artifact.artifactId)}
					aria-label={artifact.title ?? 'Untitled artifact'}
					title={artifact.title ?? 'Untitled artifact'}
				>
					{#if artifact.type === 'code'}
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
							<polyline points="16 18 22 12 16 6" />
							<polyline points="8 6 2 12 8 18" />
						</svg>
					{:else if artifact.type === 'document' || artifact.type === 'formatted_document' || artifact.type === 'rich_document'}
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
							<path d="M14 2H6a2 2 0 0 0-2 2v16a2 2 0 0 0 2 2h12a2 2 0 0 0 2-2V8z" />
							<polyline points="14 2 14 8 20 8" />
							<line x1="16" y1="13" x2="8" y2="13" />
							<line x1="16" y1="17" x2="8" y2="17" />
						</svg>
					{:else if artifact.type === 'data_table'}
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
							<rect x="3" y="3" width="18" height="18" rx="2" />
							<line x1="3" y1="9" x2="21" y2="9" />
							<line x1="3" y1="15" x2="21" y2="15" />
							<line x1="9" y1="3" x2="9" y2="21" />
						</svg>
					{:else if artifact.type === 'image'}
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
							<rect x="3" y="3" width="18" height="18" rx="2" />
							<circle cx="8.5" cy="8.5" r="1.5" />
							<polyline points="21 15 16 10 5 21" />
						</svg>
					{:else if artifact.type === 'diagram'}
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
							<rect x="3" y="3" width="6" height="4" rx="1" />
							<rect x="15" y="3" width="6" height="4" rx="1" />
							<rect x="9" y="17" width="6" height="4" rx="1" />
							<line x1="6" y1="7" x2="6" y2="12" />
							<line x1="18" y1="7" x2="18" y2="12" />
							<line x1="6" y1="12" x2="18" y2="12" />
							<line x1="12" y1="12" x2="12" y2="17" />
						</svg>
					{:else if artifact.type === 'vector_graphic'}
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
							<polygon points="12 2 2 7 12 12 22 7 12 2" />
							<polyline points="2 17 12 22 22 17" />
							<polyline points="2 12 12 17 22 12" />
						</svg>
					{:else if artifact.type === 'chart'}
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
							<line x1="18" y1="20" x2="18" y2="10" />
							<line x1="12" y1="20" x2="12" y2="4" />
							<line x1="6" y1="20" x2="6" y2="14" />
						</svg>
					{:else if artifact.type === 'spreadsheet'}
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
							<rect x="3" y="3" width="18" height="18" rx="2" />
							<line x1="3" y1="9" x2="21" y2="9" />
							<line x1="3" y1="15" x2="21" y2="15" />
							<line x1="9" y1="3" x2="9" y2="21" />
							<line x1="15" y1="3" x2="15" y2="21" />
						</svg>
					{:else if artifact.type === 'interactive_component'}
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
							<rect x="2" y="3" width="20" height="14" rx="2" />
							<line x1="8" y1="21" x2="16" y2="21" />
							<line x1="12" y1="17" x2="12" y2="21" />
						</svg>
					{:else}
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
							<path
								d="M21 16V8a2 2 0 0 0-1-1.73l-7-4a2 2 0 0 0-2 0l-7 4A2 2 0 0 0 3 8v8a2 2 0 0 0 1 1.73l7 4a2 2 0 0 0 2 0l7-4A2 2 0 0 0 21 16z"
							/>
						</svg>
					{/if}
				</button>
			{/each}
		</div>
	{:else}
		<!-- Full canvas: header + tabs + content -->
		<div class="canvas-header">
			<div class="header-title-area">
				<span class="header-title">{activeTitle ?? 'Artifacts'}</span>
				{#if isEditingActive && editIsDirty}
					<span class="dirty-badge">Edited</span>
				{:else if isViewingHistory}
					<span class="version-viewing-badge">v{selectedVersion}</span>
				{:else if currentVersion > 1}
					<span class="version-badge">v{currentVersion}</span>
				{/if}
			</div>
			<div class="header-actions">
				{#if maskStream && rawEffectiveContent}
					<button
						type="button"
						class="action-btn"
						onclick={() => (sourceRequested = !sourceRequested)}
						>{sourceRequested ? 'Preview' : 'Source'}</button
					>
				{/if}
				{#if isEditingActive}
					<button
						type="button"
						class="edit-action-btn cancel-btn"
						disabled={saving}
						onclick={handleCancelEdit}
						aria-label="Cancel editing"
					>
						Cancel
					</button>
					<button
						type="button"
						class="edit-action-btn save-btn"
						onclick={handleSave}
						disabled={saving || !editIsDirty}
						aria-label="Save changes"
					>
						{#if saving}Saving...{:else}Save{/if}
					</button>
				{/if}
				{#if showVersionBtn && !isEditingActive}
					<button
						type="button"
						class="header-btn"
						class:active={versionPanelOpen}
						onclick={handleToggleVersionPanel}
						aria-label={versionPanelOpen ? 'Close version history' : 'Open version history'}
						title="Version history"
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
				{/if}
				<button
					type="button"
					class="header-btn"
					onclick={handleMinimize}
					aria-label="Minimize canvas"
					title="Minimize"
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
						<line x1="5" y1="12" x2="19" y2="12" />
					</svg>
				</button>
				<button
					type="button"
					class="header-btn"
					onclick={handleMaximize}
					aria-label={isMaximized ? 'Restore canvas' : 'Maximize canvas'}
					title={isMaximized ? 'Restore' : 'Maximize'}
				>
					{#if isMaximized}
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
							<polyline points="4 14 10 14 10 20" />
							<polyline points="20 10 14 10 14 4" />
							<line x1="10" y1="14" x2="3" y2="21" />
							<line x1="21" y1="3" x2="14" y2="10" />
						</svg>
					{:else}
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
							<polyline points="15 3 21 3 21 9" />
							<polyline points="9 21 3 21 3 15" />
							<line x1="21" y1="3" x2="14" y2="10" />
							<line x1="3" y1="21" x2="10" y2="14" />
						</svg>
					{/if}
				</button>
				<button
					type="button"
					class="header-btn"
					onclick={handleClose}
					aria-label="Close canvas"
					title="Close"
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
						<line x1="18" y1="6" x2="6" y2="18" />
						<line x1="6" y1="6" x2="18" y2="18" />
					</svg>
				</button>
			</div>
		</div>

		{#if editIsDirty || saving}
			<div role="status">Save or discard your edits before sending this Canvas to chat.</div>
		{:else if canSendToChat}
			<div class="canvas-actions" role="toolbar" aria-label="Artifact actions">
				<button type="button" class="action-btn" onclick={handleSendToChat} title="Send to chat">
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
						<line x1="22" y1="2" x2="11" y2="13" />
						<polygon points="22 2 15 22 11 13 2 9 22 2" />
					</svg>
					<span>Send to chat</span>
				</button>
				<button
					type="button"
					class="action-btn"
					disabled={isViewingHistory}
					onclick={handleAskToModify}
					title="Ask to modify"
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
					<span>Modify</span>
				</button>
				<button type="button" class="action-btn" onclick={handleExplain} title="Explain">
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
						<path d="M9.09 9a3 3 0 0 1 5.83 1c0 2-3 3-3 3" />
						<line x1="12" y1="17" x2="12.01" y2="17" />
					</svg>
					<span>Explain</span>
				</button>
				<button
					type="button"
					class="action-btn"
					disabled={isViewingHistory}
					onclick={handleContinue}
					title="Continue"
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
						<polyline points="13 17 18 12 13 7" />
						<polyline points="6 17 11 12 6 7" />
					</svg>
					<span>Continue</span>
				</button>
			</div>
		{/if}

		{#if tabItems.length > 1}
			<ArtifactTabBar
				artifacts={tabItems}
				activeId={artifactStore.activeArtifactId}
				dirtyId={editIsDirty ? editingArtifactId : null}
				onselect={handleTabSelect}
			/>
		{/if}

		{#if artifactStore.diffLoadFailed}<div role="alert" class="save-error">
				Could not load both versions. Open the comparison again to retry.
			</div>{/if}
		{#if saveFailed && isEditingActive}<div role="alert" class="save-error">
				Could not save this version. Copy your changes before reloading.
			</div>{/if}
		<div class="canvas-body" class:with-version-panel={versionPanelOpen}>
			<div class="canvas-content" bind:this={canvasContent} inert={saving}>
				{#if artifactStore.interrupted}
					{@const draft = artifactStore.interrupted}
					<div class="stopped" role="status">
						Preview interrupted. No new version was confirmed.
						{#if draft.content}
							<details>
								<summary>View interrupted source</summary>
								<button type="button" onclick={() => navigator.clipboard.writeText(draft.content)}
									>Copy source</button
								>
								<button
									type="button"
									onclick={() => downloadSource(draft.content, draft.title, 'plain_document', null)}
									>Download source</button
								>
								<pre class="fallback-content">{draft.content}</pre>
							</details>
						{/if}
					</div>
				{/if}
				{#if activeEntry && !isDiffActive && !loadError && (loading || (maskStream && !sourceRequested) || onsettled)}
					<div class="canvas-mask" out:fade={{ duration: prefersReducedMotion.current ? 0 : 160 }}>
						<GenerationMask
							label={isImage
								? 'Generating image'
								: isDiagram
									? 'Drawing diagram'
									: loading || webPreview
										? 'Building preview'
										: 'Generating artifact'}
						/>
					</div>
				{/if}
				{#if isDiffActive && diffBaseVer !== null && diffCompareVer !== null}
					<DiffViewer
						oldContent={diffOldContent}
						newContent={diffNewContent}
						oldVersion={diffBaseVer}
						newVersion={diffCompareVer}
						viewStyle={diffViewStyle}
						onchangestyle={handleDiffChangeStyle}
						onclose={handleDiffClose}
					/>
				{:else if activeEntry}
					{#if loadError}
						<div class="empty-canvas"><span>Failed to load artifact content.</span></div>
					{:else if loading || maskStream}
						{#if maskStream && sourceRequested}<pre
								class="fallback-content">{rawEffectiveContent}</pre>{/if}
					{:else if isInterrupted && !isViewingHistory}
						<details>
							<summary>View interrupted source</summary>
							<pre class="fallback-content">{effectiveContent}</pre>
						</details>
					{:else if unavailable && !sourceRequested && !isEditingActive}
						<div class="empty-canvas">
							<span role="status">Preview unavailable for this format.</span>
							<button type="button" class="action-btn" onclick={() => (sourceRequested = true)}
								>View source</button
							>
						</div>
					{:else if !isStreaming && !isEditingActive && !isMultiFile && !effectiveContent.trim()}
						<div class="empty-canvas"><span>This version has no content.</span></div>
					{:else if !generating && isMultiFile && activeFiles}
						{#key viewKey}
							<MultiFileRenderer
								files={activeFiles}
								preview={webProject}
								allowPreview={!unavailable}
								webPage={metadata?.type === 'document'}
								{onsettled}
								isStreaming={generating}
							/>
						{/key}
					{:else if isCode}
						<CodeArtifactRenderer
							code={effectiveContent}
							{source}
							language={activeLanguage}
							isStreaming={isViewingHistory ? false : isStreaming}
							isEditing={isEditingActive && activeEntry?.artifactId === editingArtifactId}
							onstartedit={isViewingHistory ? undefined : handleStartEdit}
							oncontentchange={handleEditContentChange}
						/>
					{:else if isMarkdown}
						<MarkdownArtifactRenderer
							{source}
							content={effectiveContent}
							isStreaming={isViewingHistory ? false : isStreaming}
							type={activeType ?? 'document'}
							isEditing={isEditingActive && activeEntry?.artifactId === editingArtifactId}
							onstartedit={isViewingHistory ? undefined : handleStartEdit}
							oncontentchange={handleEditContentChange}
						/>
					{:else if isDataTable}
						<DataTableRenderer
							content={effectiveContent}
							isStreaming={isViewingHistory ? false : isStreaming}
						/>
					{:else if isImage}
						<ImageArtifactRenderer
							content={effectiveContent}
							isStreaming={isViewingHistory ? false : isStreaming}
						/>
					{:else if isDiagram}
						<DiagramArtifactRenderer
							onrepair={!isViewingHistory && canSendToChat
								? () =>
										composerBridge.prefill(
											'Please fix the selected Mermaid diagram so it renders safely. Preserve its meaning and update the same artifact.'
										)
								: undefined}
							onhistory={showVersionBtn && !isViewingHistory && !versionPanelOpen
								? handleToggleVersionPanel
								: undefined}
							content={effectiveContent}
							isStreaming={isViewingHistory ? false : isStreaming}
							isEditing={isEditingActive && activeEntry?.artifactId === editingArtifactId}
							onstartedit={isViewingHistory ? undefined : handleStartEdit}
							oncontentchange={handleEditContentChange}
						/>
					{:else if isVectorGraphic}
						<VectorGraphicRenderer
							content={effectiveContent}
							isStreaming={isViewingHistory ? false : isStreaming}
							isEditing={isEditingActive && activeEntry?.artifactId === editingArtifactId}
							onstartedit={isViewingHistory ? undefined : handleStartEdit}
							oncontentchange={handleEditContentChange}
						/>
					{:else if isChart}
						<ChartArtifactRenderer
							content={effectiveContent}
							isStreaming={isViewingHistory ? false : isStreaming}
							isEditing={isEditingActive && activeEntry?.artifactId === editingArtifactId}
							onstartedit={isViewingHistory ? undefined : handleStartEdit}
							oncontentchange={handleEditContentChange}
						/>
					{:else if isInteractiveComponent}
						{#key viewKey}
							<InteractiveComponentRenderer
								{onsettled}
								webPage={activeType === 'document'}
								content={effectiveContent}
								isStreaming={isViewingHistory ? false : isStreaming}
								isEditing={isEditingActive && activeEntry?.artifactId === editingArtifactId}
								onstartedit={isViewingHistory ? undefined : handleStartEdit}
								oncontentchange={handleEditContentChange}
							/>
						{/key}
					{:else if isSpreadsheet}
						{#key activeEntry.artifactId + String(selectedVersion)}
							<SpreadsheetRenderer
								readonly={isViewingHistory}
								content={effectiveContent}
								isStreaming={isViewingHistory ? false : isStreaming}
								isEditing={isEditingActive && activeEntry?.artifactId === editingArtifactId}
								onstartedit={isViewingHistory ? undefined : handleStartEdit}
								oncontentchange={handleEditContentChange}
							/>
						{/key}
					{:else}
						<div class="fallback-renderer">
							<div class="fallback-header">
								<span class="fallback-type-label">{activeType ?? 'artifact'}</span>
								<span class="fallback-notice">Unknown artifact type — displaying raw content</span>
							</div>
							<pre
								class="fallback-content">{effectiveContent}{#if isStreaming && !isViewingHistory}<span
										class="streaming-cursor"
										aria-hidden="true"></span>{/if}</pre>
						</div>
					{/if}

					{#if isTruncated && !maskStream && !showFullContent && !isEditingActive}
						<div class="truncation-notice">
							<span>Preview shortened. Edit, copy and download use the full source.</span>
							<button
								type="button"
								class="truncation-expand-btn"
								onclick={() => (showFullContent = true)}
							>
								Show full content
							</button>
						</div>
					{/if}

					{#if isInterrupted && !isViewingHistory}
						<div class="interruption-notice" role="status">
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
							<span>Generation interrupted</span>
						</div>
					{/if}
				{:else if !artifactStore.interrupted}
					<div class="empty-canvas">
						<div class="empty-inner">
							<svg
								width="32"
								height="32"
								viewBox="0 0 24 24"
								fill="none"
								stroke="currentColor"
								stroke-width="1.5"
								stroke-linecap="round"
								stroke-linejoin="round"
								aria-hidden="true"
								class="empty-icon"
							>
								<path
									d="M21 16V8a2 2 0 0 0-1-1.73l-7-4a2 2 0 0 0-2 0l-7 4A2 2 0 0 0 3 8v8a2 2 0 0 0 1 1.73l7 4a2 2 0 0 0 2 0l7-4A2 2 0 0 0 21 16z"
								/>
							</svg>
							<span>No artifacts yet</span>
						</div>
					</div>
				{/if}
			</div>

			{#if versionPanelOpen}
				<VersionHistoryPanel
					{versions}
					{currentVersion}
					{selectedVersion}
					onselect={handleSelectVersion}
					onclearselection={handleClearVersionSelection}
					oncompare={handleCompare}
				/>
			{/if}
		</div>

		{#if allArtifacts.length > 0}
			<div class="canvas-footer">
				{allArtifacts.length}
				{allArtifacts.length === 1 ? 'artifact' : 'artifacts'}
			</div>
		{/if}
	{/if}
</div>

<style>
	.canvas-mask {
		position: absolute;
		inset: 0;
		z-index: 2;
		background: var(--color-surface);
	}
	.stopped {
		padding: var(--space-3);
		overflow: auto;
		max-height: 50%;
	}

	.canvas-panel {
		container: canvas / inline-size;
		display: flex;
		flex-direction: column;
		height: 100%;
		background: var(--color-surface);
		border-left: 1px solid var(--color-border-subtle);
		overflow: hidden;
	}

	.canvas-panel.maximized {
		position: absolute;
		inset: 0;
		z-index: var(--z-dropdown);
		border-left: none;
	}

	.canvas-panel.minimized {
		width: 48px;
		min-width: 48px;
	}

	.canvas-header {
		display: flex;
		align-items: center;
		justify-content: space-between;
		padding: var(--space-2) var(--space-3);
		border-bottom: 1px solid var(--color-border-subtle);
		min-height: 44px;
		flex-shrink: 0;
	}

	.header-title-area {
		display: flex;
		align-items: center;
		gap: var(--space-2);
		flex: 1;
		min-width: 0;
	}

	.header-title {
		font-size: var(--font-size-sm);
		font-weight: var(--font-weight-semibold);
		color: var(--color-text-primary);
		overflow: hidden;
		text-overflow: ellipsis;
		white-space: nowrap;
		min-width: 0;
	}

	.version-badge {
		font-size: var(--font-size-xs);
		color: var(--color-text-tertiary);
		background: var(--color-surface-sunken);
		padding: 0 var(--space-1_5);
		border-radius: var(--radius-full);
		flex-shrink: 0;
		line-height: 1.6;
	}

	.dirty-badge {
		font-size: var(--font-size-xs);
		color: var(--color-feedback-warning-fg);
		background: var(--color-feedback-warning-bg);
		border: 1px solid var(--color-feedback-warning-border);
		padding: 0 var(--space-1_5);
		border-radius: var(--radius-full);
		flex-shrink: 0;
		line-height: 1.6;
	}

	.version-viewing-badge {
		font-size: var(--font-size-xs);
		color: var(--color-feedback-warning-fg);
		background: var(--color-feedback-warning-bg);
		border: 1px solid var(--color-feedback-warning-border);
		padding: 0 var(--space-1_5);
		border-radius: var(--radius-full);
		flex-shrink: 0;
		line-height: 1.6;
	}

	.header-actions {
		display: flex;
		align-items: center;
		gap: var(--space-1);
		flex-shrink: 0;
	}

	.edit-action-btn {
		display: flex;
		align-items: center;
		padding: var(--space-1) var(--space-2_5);
		border: 1px solid var(--color-border-subtle);
		border-radius: var(--radius-md);
		font-size: var(--font-size-xs);
		font-family: var(--font-sans);
		cursor: pointer;
		transition:
			background-color var(--duration-fast) var(--ease-out),
			color var(--duration-fast) var(--ease-out),
			border-color var(--duration-fast) var(--ease-out);
	}

	.edit-action-btn:focus-visible {
		outline: 2px solid var(--color-border-focus);
		outline-offset: -1px;
	}

	.cancel-btn {
		background: var(--color-surface);
		color: var(--color-text-secondary);
	}

	.cancel-btn:hover {
		background: var(--color-state-hover-bg);
		color: var(--color-text-primary);
	}

	.save-btn {
		background: var(--color-accent-base);
		color: var(--color-accent-text);
		border-color: var(--color-accent-base);
	}

	.save-btn:hover:not(:disabled) {
		background: var(--color-accent-hover);
		border-color: var(--color-accent-hover);
	}

	.save-btn:disabled {
		opacity: 0.5;
		cursor: not-allowed;
	}

	.header-btn {
		display: flex;
		align-items: center;
		justify-content: center;
		width: 32px;
		height: 32px;
		border: none;
		background: none;
		color: var(--color-text-secondary);
		cursor: pointer;
		border-radius: var(--radius-sm);
		transition:
			background-color var(--duration-fast) var(--ease-out),
			color var(--duration-fast) var(--ease-out);
	}

	.header-btn:hover {
		background: var(--color-state-hover-bg);
		color: var(--color-text-primary);
	}

	.header-btn.active {
		background: var(--color-accent-subtle-bg);
		color: var(--color-accent-base);
	}

	.header-btn:focus-visible {
		outline: 2px solid var(--color-border-focus);
		outline-offset: -2px;
	}

	.canvas-body {
		min-height: 0;
		flex: 1;
		display: flex;
		overflow: hidden;
	}

	@container canvas (max-width: 40rem) {
		.canvas-content {
			--initial-diff-view: inline;
		}
		.canvas-body.with-version-panel {
			flex-direction: column;
		}
	}
	.canvas-content {
		min-height: 0;
		min-width: 0;
		position: relative;
		flex: 1;
		overflow: hidden;
		display: flex;
		flex-direction: column;
	}

	.empty-canvas {
		flex: 1;
		display: flex;
		align-items: center;
		justify-content: center;
		color: var(--color-text-tertiary);
		font-size: var(--font-size-sm);
	}

	.empty-inner {
		display: flex;
		flex-direction: column;
		align-items: center;
		gap: var(--space-3);
	}

	.empty-icon {
		opacity: 0.4;
	}

	/* Minimized strip */
	.minimized-strip {
		display: flex;
		flex-direction: column;
		align-items: center;
		padding-top: var(--space-3);
		gap: var(--space-2);
	}

	.minimized-item {
		display: flex;
		align-items: center;
		justify-content: center;
		width: 36px;
		height: 36px;
		border: none;
		background: none;
		color: var(--color-text-secondary);
		cursor: pointer;
		border-radius: var(--radius-md);
		transition:
			background-color var(--duration-fast) var(--ease-out),
			color var(--duration-fast) var(--ease-out);
	}

	.minimized-item:hover {
		background: var(--color-state-hover-bg);
		color: var(--color-text-primary);
	}

	.minimized-item.active {
		background: var(--color-accent-subtle-bg);
		color: var(--color-accent-emphasis);
	}

	.save-error {
		padding: var(--space-3);
		color: var(--color-text-primary);
		background: var(--color-surface-elevated);
	}
	/* Fallback renderer */
	.fallback-renderer {
		display: flex;
		flex-direction: column;
		height: 100%;
		overflow: hidden;
		font-family: var(--font-mono);
		font-size: var(--font-size-sm);
	}

	.fallback-header {
		display: flex;
		align-items: center;
		padding: var(--space-2) var(--space-3);
		border-bottom: 1px solid var(--color-border-subtle);
		background: var(--color-surface-sunken);
		flex-shrink: 0;
	}

	.fallback-type-label {
		font-size: var(--font-size-xs);
		color: var(--color-text-tertiary);
		text-transform: lowercase;
	}

	.fallback-notice {
		font-size: var(--font-size-xs);
		color: var(--color-feedback-warning-fg);
		font-weight: var(--font-weight-normal);
	}

	.fallback-content {
		flex: 1;
		overflow: auto;
		margin: 0;
		padding: var(--space-3);
		line-height: var(--line-height-relaxed);
		white-space: pre-wrap;
		word-break: break-word;
		color: var(--color-text-primary);
		font-family: var(--font-mono);
		font-size: var(--font-size-sm);
	}

	.streaming-cursor {
		display: inline-block;
		width: 2px;
		height: 1em;
		background: var(--color-accent-base);
		vertical-align: text-bottom;
		margin-left: 1px;
		animation: blink 1s step-end infinite;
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

	/* Canvas actions toolbar */
	.canvas-actions {
		display: flex;
		align-items: center;
		gap: var(--space-1);
		padding: var(--space-1_5) var(--space-3);
		border-bottom: 1px solid var(--color-border-subtle);
		flex-wrap: wrap;
		flex-shrink: 0;
	}
	.action-btn {
		display: inline-flex;
		align-items: center;
		gap: var(--space-1_5);
		padding: var(--space-1) var(--space-2);
		border: 1px solid var(--color-border-subtle);
		background: var(--color-surface);
		color: var(--color-text-secondary);
		cursor: pointer;
		border-radius: var(--radius-md);
		font-size: var(--font-size-xs);
		white-space: nowrap;
		transition:
			border-color var(--duration-fast) var(--ease-out),
			background-color var(--duration-fast) var(--ease-out),
			color var(--duration-fast) var(--ease-out);
	}

	.action-btn:hover {
		border-color: var(--color-border-default);
		background: var(--color-state-hover-bg);
		color: var(--color-text-primary);
	}

	.action-btn:focus-visible {
		outline: 2px solid var(--color-border-focus);
		outline-offset: -1px;
	}

	/* Content truncation notice */
	.truncation-notice {
		display: flex;
		align-items: center;
		gap: var(--space-2);
		padding: var(--space-2) var(--space-3);
		background: var(--color-feedback-warning-bg);
		border-top: 1px solid var(--color-feedback-warning-border);
		font-size: var(--font-size-xs);
		color: var(--color-feedback-warning-fg);
		flex-shrink: 0;
	}

	.truncation-expand-btn {
		border: none;
		background: none;
		color: var(--color-link);
		font-size: var(--font-size-xs);
		cursor: pointer;
		text-decoration: underline;
		padding: 0;
		font-family: var(--font-sans);
	}

	.truncation-expand-btn:hover {
		color: var(--color-accent-base);
	}

	.truncation-expand-btn:focus-visible {
		outline: 2px solid var(--color-border-focus);
		outline-offset: 2px;
	}

	/* Streaming interruption notice */
	.interruption-notice {
		display: flex;
		align-items: center;
		gap: var(--space-2);
		padding: var(--space-2) var(--space-3);
		background: var(--color-feedback-warning-bg);
		border-top: 1px solid var(--color-feedback-warning-border);
		font-size: var(--font-size-xs);
		color: var(--color-feedback-warning-fg);
		flex-shrink: 0;
	}

	/* Canvas footer */
	.canvas-footer {
		display: flex;
		align-items: center;
		justify-content: flex-end;
		padding: var(--space-1) var(--space-3);
		border-top: 1px solid var(--color-border-subtle);
		font-size: var(--font-size-xs);
		color: var(--color-text-tertiary);
		flex-shrink: 0;
	}
</style>
