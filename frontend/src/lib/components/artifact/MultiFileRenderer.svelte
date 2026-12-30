<!--
  Nyravio — Open-Source AI Workspace

  Copyright (c) 2026 Aleksandr Listopad.
  Developed by EvaCortex Lab.

  Licensed under the Apache License, Version 2.0 (the "License");
  You may not use this file except in compliance with the License.
  You may obtain a copy of the License at:

      https://www.apache.org/licenses/LICENSE-2.0

  SPDX-License-Identifier: Apache-2.0
-->
<script lang="ts">
	import { onMount } from 'svelte';
	import GenerationMask from '../GenerationMask.svelte';
	import { SvelteMap, SvelteSet } from 'svelte/reactivity';
	import type { ArtifactFile } from '#lib/artifact/types.ts';
	import {
		buildFileTree,
		resolveRendererKind,
		resolveLanguageFromPath,
		detectEntryPoint,
		formatFileSize
	} from '#lib/artifact/file-tree-utils.ts';
	import FileTreePanel from './FileTreePanel.svelte';
	import FileTabs from './FileTabs.svelte';
	import CodeArtifactRenderer from './CodeArtifactRenderer.svelte';
	import MarkdownArtifactRenderer from './MarkdownArtifactRenderer.svelte';
	import ImageArtifactRenderer from './ImageArtifactRenderer.svelte';
	import VectorGraphicRenderer from './VectorGraphicRenderer.svelte';
	import DataTableRenderer from './DataTableRenderer.svelte';

	const MAX_TABS = 15;
	const MIN_TREE_WIDTH = 120;
	const DEFAULT_TREE_WIDTH = 200;
	const STORAGE_KEY = 'nyravio-file-tree-width';

	let {
		files,
		preview = false,
		allowPreview = true,
		webPage = false,
		onsettled,
		isStreaming = false
	}: {
		files: ArtifactFile[];
		preview?: boolean;
		allowPreview?: boolean;
		webPage?: boolean;
		onsettled?: () => void;
		isStreaming?: boolean;
	} = $props();

	// Local state
	let openTabs: Array<{ path: string; lastAccessed: number }> = $state([]);
	let activeFilePath: string | null = $state(null);
	let treeWidth = $state(loadTreeWidth());
	let treeCollapsed = $state(false);
	let expandedFolders: SvelteSet<string> = new SvelteSet();
	let previewMode = $state(false);
	let previewFailed = $state(false);
	let containerRef: HTMLDivElement | undefined = $state(undefined);
	let draggingTree = $state(false);

	// File preview (lazy loaded)
	let FilePreviewFrame: typeof import('./FilePreviewFrame.svelte').default | null = $state(null);

	// Derived
	const treeNodes = $derived(buildFileTree(files));
	const fileMap = $derived.by(() => {
		const m = new SvelteMap<string, ArtifactFile>();
		for (const f of files) {
			m.set(f.path.replace(/^\/+/, ''), f);
		}
		return m;
	});
	const activeFile = $derived(activeFilePath ? (fileMap.get(activeFilePath) ?? null) : null);
	const rendererKind = $derived(
		activeFile ? resolveRendererKind(activeFile.path, activeFile.contentType) : null
	);
	const activeLanguage = $derived(activeFile ? resolveLanguageFromPath(activeFile.path) : null);
	const entryPoint = $derived(detectEntryPoint(files));
	const hasPreview = $derived(allowPreview && entryPoint !== null);

	const tabItems = $derived(
		openTabs.map((t) => {
			const parts = t.path.split('/');
			return { path: t.path, name: parts[parts.length - 1], isDirty: false };
		})
	);

	const totalSize = $derived(files.reduce((sum, f) => sum + f.content.length, 0));

	function loadTreeWidth(): number {
		try {
			const stored = localStorage.getItem(STORAGE_KEY);
			if (stored) {
				const val = parseInt(stored, 10);
				if (val >= MIN_TREE_WIDTH) return val;
			}
		} catch {
			// SSR or storage error
		}
		return DEFAULT_TREE_WIDTH;
	}

	function saveTreeWidth(w: number): void {
		try {
			localStorage.setItem(STORAGE_KEY, String(w));
		} catch {
			// SSR or storage error
		}
	}

	// Auto-open entry point or first file
	onMount(() => {
		if (files.length > 0) {
			const target = entryPoint ?? files[0].path.replace(/^\/+/, '');
			openFile(target);
			if (preview && hasPreview && !isStreaming) void togglePreview();
			// Expand folders for the auto-opened file
			autoExpandPath(target);
		}
	});

	// Expand folders along a path
	function autoExpandPath(filePath: string): void {
		const parts = filePath.split('/');
		for (let i = 1; i < parts.length; i++) {
			expandedFolders.add(parts.slice(0, i).join('/'));
		}
	}

	function openFile(path: string): void {
		const existing = openTabs.find((t) => t.path === path);
		if (existing) {
			existing.lastAccessed = Date.now();
			openTabs = [...openTabs];
		} else {
			// LRU eviction if at max
			if (openTabs.length >= MAX_TABS) {
				let lruIndex = 0;
				let lruTime = Infinity;
				for (let i = 0; i < openTabs.length; i++) {
					if (openTabs[i].path !== activeFilePath && openTabs[i].lastAccessed < lruTime) {
						lruTime = openTabs[i].lastAccessed;
						lruIndex = i;
					}
				}
				openTabs.splice(lruIndex, 1);
			}
			openTabs = [...openTabs, { path, lastAccessed: Date.now() }];
		}
		activeFilePath = path;
		if (previewMode) onsettled?.();
		previewMode = false;
		autoExpandPath(path);
	}

	function closeTab(path: string): void {
		const idx = openTabs.findIndex((t) => t.path === path);
		if (idx < 0) return;
		openTabs = openTabs.filter((t) => t.path !== path);
		if (activeFilePath === path) {
			// Switch to adjacent tab or null
			if (openTabs.length > 0) {
				const next = Math.min(idx, openTabs.length - 1);
				activeFilePath = openTabs[next].path;
			} else {
				activeFilePath = null;
			}
		}
	}

	function toggleFolder(path: string): void {
		if (expandedFolders.has(path)) {
			expandedFolders.delete(path);
		} else {
			expandedFolders.add(path);
		}
	}

	function downloadFile(path: string): void {
		const file = fileMap.get(path);
		if (!file) return;
		const parts = path.split('/');
		const filename = parts[parts.length - 1];
		const blob = new Blob([file.content], { type: 'text/plain;charset=utf-8' });
		const url = URL.createObjectURL(blob);
		const a = document.createElement('a');
		a.href = url;
		a.download = filename;
		document.body.appendChild(a);
		a.click();
		document.body.removeChild(a);
		URL.revokeObjectURL(url);
	}

	function downloadAll(): void {
		for (let i = 0; i < files.length; i++) {
			setTimeout(() => downloadFile(files[i].path.replace(/^\/+/, '')), i * 50);
		}
	}

	function copyPath(path: string): void {
		navigator.clipboard.writeText(path);
	}

	function copyContent(path: string): void {
		const file = fileMap.get(path);
		if (file) navigator.clipboard.writeText(file.content);
	}

	async function togglePreview(): Promise<void> {
		if (isStreaming || !hasPreview) return;
		previewFailed = false;
		if (previewMode) {
			onsettled?.();
			previewMode = false;
			return;
		}
		previewMode = true;
		if (!FilePreviewFrame) {
			try {
				FilePreviewFrame = (await import('./FilePreviewFrame.svelte')).default;
			} catch {
				previewFailed = true;
				onsettled?.();
			}
		}
	}

	// Tree resize via pointer events
	function handleResizePointerDown(e: PointerEvent): void {
		draggingTree = true;
		(e.target as HTMLElement).setPointerCapture(e.pointerId);
	}

	function handleResizePointerMove(e: PointerEvent): void {
		if (!draggingTree || !containerRef) return;
		const rect = containerRef.getBoundingClientRect();
		const maxWidth = rect.width * 0.4;
		const newWidth = Math.max(MIN_TREE_WIDTH, Math.min(maxWidth, e.clientX - rect.left));
		treeWidth = newWidth;
	}

	function handleResizePointerUp(e: PointerEvent): void {
		if (!draggingTree) return;
		draggingTree = false;
		(e.target as HTMLElement).releasePointerCapture(e.pointerId);
		saveTreeWidth(treeWidth);
	}

	function handleResizeKeydown(e: KeyboardEvent): void {
		if (e.key === 'ArrowLeft') {
			e.preventDefault();
			treeWidth = Math.max(MIN_TREE_WIDTH, treeWidth - 20);
			saveTreeWidth(treeWidth);
		} else if (e.key === 'ArrowRight') {
			e.preventDefault();
			const maxWidth = containerRef ? containerRef.getBoundingClientRect().width * 0.4 : 400;
			treeWidth = Math.min(maxWidth, treeWidth + 20);
			saveTreeWidth(treeWidth);
		}
	}

	function toggleTreeCollapse(): void {
		treeCollapsed = !treeCollapsed;
	}
</script>

<div class="multi-file-renderer" bind:this={containerRef}>
	<!-- File tree panel -->
	{#if !treeCollapsed}
		<div class="tree-sidebar" style:width="{treeWidth}px">
			<div class="tree-header">
				<span class="tree-title">Files</span>
				<span class="tree-count">{files.length}</span>
				<button
					type="button"
					class="tree-collapse-btn"
					aria-label="Collapse file tree"
					onclick={toggleTreeCollapse}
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
						<polyline points="11 17 6 12 11 7" />
						<polyline points="18 17 13 12 18 7" />
					</svg>
				</button>
			</div>
			<FileTreePanel
				nodes={treeNodes}
				{activeFilePath}
				{expandedFolders}
				onfileselect={openFile}
				ontogglefolder={toggleFolder}
				ondownloadfile={downloadFile}
				oncopypath={copyPath}
				oncopycontent={copyContent}
			/>
			<div class="tree-footer">
				<span class="tree-footer-text"
					>{files.length} files &middot; {formatFileSize(totalSize)}</span
				>
			</div>
		</div>

		<!-- svelte-ignore a11y_no_noninteractive_tabindex -->
		<!-- svelte-ignore a11y_no_noninteractive_element_interactions -->
		<div
			class="tree-resize-handle"
			class:dragging={draggingTree}
			role="separator"
			aria-orientation="vertical"
			aria-label="Resize file tree"
			aria-valuenow={Math.round(treeWidth)}
			tabindex="0"
			onpointerdown={handleResizePointerDown}
			onpointermove={handleResizePointerMove}
			onpointerup={handleResizePointerUp}
			onkeydown={handleResizeKeydown}
		>
			<div class="resize-line"></div>
		</div>
	{/if}

	<!-- Main content area -->
	<div class="content-area">
		<!-- Action bar (above tabs) -->
		<div class="content-header">
			{#if treeCollapsed}
				<button
					type="button"
					class="tree-expand-btn"
					aria-label="Show file tree"
					onclick={toggleTreeCollapse}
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
				</button>
			{/if}

			<FileTabs
				tabs={tabItems}
				activeTabPath={activeFilePath}
				onselect={openFile}
				onclose={closeTab}
			/>

			<div class="content-actions">
				{#if hasPreview && !isStreaming}
					<button
						type="button"
						class="action-btn"
						class:active={previewMode}
						aria-label={previewMode ? 'Show code' : 'Preview'}
						aria-pressed={previewMode}
						onclick={togglePreview}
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
							{#if previewMode}
								<polyline points="16 18 22 12 16 6" />
								<polyline points="8 6 2 12 8 18" />
							{:else}
								<rect x="2" y="3" width="20" height="14" rx="2" ry="2" />
								<line x1="8" y1="21" x2="16" y2="21" />
								<line x1="12" y1="17" x2="12" y2="21" />
							{/if}
						</svg>
					</button>
				{/if}

				{#if activeFile}
					<button
						type="button"
						class="action-btn"
						aria-label="Download file"
						onclick={() => activeFilePath && downloadFile(activeFilePath)}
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
							<path d="M21 15v4a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2v-4" />
							<polyline points="7 10 12 15 17 10" />
							<line x1="12" y1="15" x2="12" y2="3" />
						</svg>
					</button>
				{/if}

				<button
					type="button"
					class="action-btn"
					aria-label="Download all files"
					onclick={downloadAll}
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
						<path d="M21 15v4a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2v-4" />
						<polyline points="7 10 12 15 17 10" />
						<line x1="12" y1="15" x2="12" y2="3" />
						<line x1="3" y1="3" x2="21" y2="3" />
					</svg>
				</button>
			</div>
		</div>

		<!-- File content -->
		<div class="content-body">
			{#if previewMode && previewFailed}
				<p role="alert">Preview unavailable. Select Show code to inspect the files.</p>
			{:else if isStreaming || (previewMode && !FilePreviewFrame)}
				{#if !onsettled}<GenerationMask label="Building preview" />{/if}
			{:else if previewMode && FilePreviewFrame && entryPoint}
				{@const PreviewFrame = FilePreviewFrame}
				{@const entryFile = fileMap.get(entryPoint)}
				{#if entryFile}
					<PreviewFrame
						{webPage}
						{onsettled}
						{entryFile}
						{files}
						dark={document.documentElement.dataset.theme === 'dark'}
					/>
				{/if}
			{:else if activeFile}
				{#if rendererKind === 'code'}
					<CodeArtifactRenderer code={activeFile.content} language={activeLanguage} {isStreaming} />
				{:else if rendererKind === 'markdown'}
					<MarkdownArtifactRenderer content={activeFile.content} {isStreaming} type="document" />
				{:else if rendererKind === 'image'}
					<ImageArtifactRenderer content={activeFile.content} {isStreaming} />
				{:else if rendererKind === 'svg'}
					<VectorGraphicRenderer content={activeFile.content} {isStreaming} />
				{:else if rendererKind === 'html'}
					<div class="html-source-view">
						<CodeArtifactRenderer code={activeFile.content} language="html" {isStreaming} />
					</div>
				{:else if rendererKind === 'data_table'}
					<DataTableRenderer content={activeFile.content} {isStreaming} />
				{:else}
					<CodeArtifactRenderer code={activeFile.content} language={null} {isStreaming} />
				{/if}
			{:else}
				<div class="empty-content">
					<p class="empty-text">Select a file from the tree to view its content</p>
				</div>
			{/if}
		</div>
	</div>
</div>

<style>
	.multi-file-renderer {
		display: flex;
		width: 100%;
		height: 100%;
		overflow: hidden;
	}

	.tree-sidebar {
		display: flex;
		flex-direction: column;
		flex-shrink: 0;
		border-right: 1px solid var(--color-border-subtle);
		background: var(--color-surface);
		min-width: 120px;
		overflow: hidden;
	}

	.tree-header {
		display: flex;
		align-items: center;
		gap: var(--space-1);
		padding: var(--space-1_5) var(--space-2);
		border-bottom: 1px solid var(--color-border-subtle);
		flex-shrink: 0;
	}

	.tree-title {
		font-size: var(--font-size-xs);
		font-weight: 600;
		color: var(--color-text-secondary);
		text-transform: uppercase;
		letter-spacing: var(--tracking-wide);
		flex: 1;
	}

	.tree-count {
		font-size: var(--font-size-xs);
		color: var(--color-text-tertiary);
		background: var(--color-state-hover-bg);
		padding: 0 var(--space-1);
		border-radius: var(--radius-full);
		line-height: 1.6;
	}

	.tree-collapse-btn,
	.tree-expand-btn {
		display: flex;
		align-items: center;
		justify-content: center;
		width: 24px;
		height: 24px;
		border: none;
		border-radius: var(--radius-sm);
		background: none;
		color: var(--color-text-tertiary);
		cursor: pointer;
		flex-shrink: 0;
	}

	.tree-collapse-btn:hover,
	.tree-expand-btn:hover {
		background: var(--color-state-hover-bg);
		color: var(--color-text-primary);
	}

	.tree-footer {
		padding: var(--space-1) var(--space-2);
		border-top: 1px solid var(--color-border-subtle);
		flex-shrink: 0;
	}

	.tree-footer-text {
		font-size: var(--font-size-xs);
		color: var(--color-text-tertiary);
	}

	.tree-resize-handle {
		width: 8px;
		flex-shrink: 0;
		cursor: col-resize;
		display: flex;
		align-items: center;
		justify-content: center;
		touch-action: none;
		outline: none;
	}

	.resize-line {
		width: 2px;
		height: 100%;
		background: var(--color-border-subtle);
		border-radius: 1px;
		transition:
			width 0.1s ease,
			background-color 0.1s ease;
	}

	.tree-resize-handle:hover .resize-line,
	.tree-resize-handle.dragging .resize-line {
		width: 4px;
		background: var(--color-accent-base);
	}

	.tree-resize-handle:focus-visible {
		outline: 2px solid var(--color-accent-base);
		outline-offset: -2px;
	}

	.content-area {
		flex: 1;
		display: flex;
		flex-direction: column;
		min-width: 0;
		overflow: hidden;
	}

	.content-header {
		display: flex;
		align-items: stretch;
		flex-shrink: 0;
		min-height: 0;
	}

	.content-actions {
		display: flex;
		align-items: center;
		gap: var(--space-0_5);
		padding: 0 var(--space-1);
		flex-shrink: 0;
		border-bottom: 1px solid var(--color-border-subtle);
	}

	.action-btn {
		display: flex;
		align-items: center;
		justify-content: center;
		width: 28px;
		height: 28px;
		border: none;
		border-radius: var(--radius-sm);
		background: none;
		color: var(--color-text-tertiary);
		cursor: pointer;
	}

	.action-btn:hover {
		background: var(--color-state-hover-bg);
		color: var(--color-text-primary);
	}

	.action-btn.active {
		color: var(--color-accent-base);
		background: var(--color-accent-subtle-bg);
	}

	.content-body {
		flex: 1;
		overflow: hidden;
		display: flex;
		flex-direction: column;
	}

	.html-source-view {
		flex: 1;
		overflow: hidden;
		display: flex;
		flex-direction: column;
	}

	.empty-content {
		flex: 1;
		display: flex;
		align-items: center;
		justify-content: center;
	}

	.empty-text {
		font-size: var(--font-size-sm);
		color: var(--color-text-tertiary);
	}

	@media (prefers-reduced-motion: reduce) {
		.resize-line {
			transition: none;
		}
	}
</style>
