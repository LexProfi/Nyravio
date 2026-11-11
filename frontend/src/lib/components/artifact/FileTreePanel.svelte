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
	import type { FileTreeNode } from '#lib/artifact/file-tree-utils.ts';
	import { getFileIconKind, formatFileSize } from '#lib/artifact/file-tree-utils.ts';
	import FileContextMenu from './FileContextMenu.svelte';

	let {
		nodes,
		activeFilePath = null,
		expandedFolders,
		onfileselect,
		ontogglefolder,
		ondownloadfile,
		oncopypath,
		oncopycontent
	}: {
		nodes: FileTreeNode[];
		activeFilePath: string | null;
		expandedFolders: Set<string>;
		onfileselect: (path: string) => void;
		ontogglefolder: (path: string) => void;
		ondownloadfile: (path: string) => void;
		oncopypath: (path: string) => void;
		oncopycontent: (path: string) => void;
	} = $props();

	let contextMenu: { x: number; y: number; node: FileTreeNode } | null = $state(null);

	function handleContextMenu(e: MouseEvent, node: FileTreeNode) {
		if (node.isDirectory) return;
		e.preventDefault();
		contextMenu = { x: e.clientX, y: e.clientY, node };
	}

	function handleNodeClick(node: FileTreeNode) {
		if (node.isDirectory) {
			ontogglefolder(node.path);
		} else {
			onfileselect(node.path);
		}
	}

	function handleNodeKeydown(e: KeyboardEvent, node: FileTreeNode) {
		if (e.key === 'Enter' || e.key === ' ') {
			e.preventDefault();
			handleNodeClick(node);
		} else if (e.key === 'ArrowRight' && node.isDirectory) {
			e.preventDefault();
			if (!expandedFolders.has(node.path)) ontogglefolder(node.path);
		} else if (e.key === 'ArrowLeft' && node.isDirectory) {
			e.preventDefault();
			if (expandedFolders.has(node.path)) ontogglefolder(node.path);
		}
	}
</script>

{#snippet treeNodes(items: FileTreeNode[], depth: number)}
	{#each items as node (node.path)}
		{@const isExpanded = expandedFolders.has(node.path)}
		{@const isActive = node.path === activeFilePath}
		{@const iconKind = node.isDirectory ? 'folder' : getFileIconKind(node.path)}
		{@const fileSize = node.file ? node.file.content.length : 0}

		<div
			class="tree-item"
			class:active={isActive}
			class:directory={node.isDirectory}
			role="treeitem"
			aria-expanded={node.isDirectory ? isExpanded : undefined}
			aria-selected={isActive}
			tabindex={isActive ? 0 : -1}
			style:padding-left="{depth * 12 + 8}px"
			onclick={() => handleNodeClick(node)}
			onkeydown={(e) => handleNodeKeydown(e, node)}
			oncontextmenu={(e) => handleContextMenu(e, node)}
		>
			{#if node.isDirectory}
				<svg
					class="tree-chevron"
					class:expanded={isExpanded}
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
					<polyline points="9 18 15 12 9 6" />
				</svg>
			{:else}
				<span class="tree-icon-spacer"></span>
			{/if}

			<svg
				class="tree-icon"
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
				{#if iconKind === 'folder'}
					{#if isExpanded}
						<path d="M22 19a2 2 0 0 1-2 2H4a2 2 0 0 1-2-2V5a2 2 0 0 1 2-2h5l2 3h9a2 2 0 0 1 2 2z" />
						<line x1="9" y1="14" x2="15" y2="14" />
					{:else}
						<path d="M22 19a2 2 0 0 1-2 2H4a2 2 0 0 1-2-2V5a2 2 0 0 1 2-2h5l2 3h9a2 2 0 0 1 2 2z" />
					{/if}
				{:else if iconKind === 'code'}
					<polyline points="16 18 22 12 16 6" />
					<polyline points="8 6 2 12 8 18" />
				{:else if iconKind === 'markup'}
					<polyline points="16 18 22 12 16 6" />
					<polyline points="8 6 2 12 8 18" />
				{:else if iconKind === 'style'}
					<rect x="3" y="3" width="18" height="18" rx="2" ry="2" />
					<line x1="3" y1="9" x2="21" y2="9" />
					<line x1="9" y1="21" x2="9" y2="9" />
				{:else if iconKind === 'config'}
					<circle cx="12" cy="12" r="3" />
					<path
						d="M19.4 15a1.65 1.65 0 0 0 .33 1.82l.06.06a2 2 0 0 1-2.83 2.83l-.06-.06a1.65 1.65 0 0 0-1.82-.33 1.65 1.65 0 0 0-1 1.51V21a2 2 0 0 1-4 0v-.09A1.65 1.65 0 0 0 9 19.4a1.65 1.65 0 0 0-1.82.33l-.06.06a2 2 0 0 1-2.83-2.83l.06-.06A1.65 1.65 0 0 0 4.68 15a1.65 1.65 0 0 0-1.51-1H3a2 2 0 0 1 0-4h.09A1.65 1.65 0 0 0 4.6 9a1.65 1.65 0 0 0-.33-1.82l-.06-.06a2 2 0 0 1 2.83-2.83l.06.06A1.65 1.65 0 0 0 9 4.68a1.65 1.65 0 0 0 1-1.51V3a2 2 0 0 1 4 0v.09a1.65 1.65 0 0 0 1 1.51 1.65 1.65 0 0 0 1.82-.33l.06-.06a2 2 0 0 1 2.83 2.83l-.06.06A1.65 1.65 0 0 0 19.4 9a1.65 1.65 0 0 0 1.51 1H21a2 2 0 0 1 0 4h-.09a1.65 1.65 0 0 0-1.51 1z"
					/>
				{:else if iconKind === 'image'}
					<rect x="3" y="3" width="18" height="18" rx="2" ry="2" />
					<circle cx="8.5" cy="8.5" r="1.5" />
					<polyline points="21 15 16 10 5 21" />
				{:else if iconKind === 'markdown'}
					<path d="M14 2H6a2 2 0 0 0-2 2v16a2 2 0 0 0 2 2h12a2 2 0 0 0 2-2V8z" />
					<polyline points="14 2 14 8 20 8" />
					<line x1="16" y1="13" x2="8" y2="13" />
					<line x1="16" y1="17" x2="8" y2="17" />
				{:else if iconKind === 'data'}
					<line x1="8" y1="6" x2="21" y2="6" />
					<line x1="8" y1="12" x2="21" y2="12" />
					<line x1="8" y1="18" x2="21" y2="18" />
					<line x1="3" y1="6" x2="3.01" y2="6" />
					<line x1="3" y1="12" x2="3.01" y2="12" />
					<line x1="3" y1="18" x2="3.01" y2="18" />
				{:else}
					<path d="M14 2H6a2 2 0 0 0-2 2v16a2 2 0 0 0 2 2h12a2 2 0 0 0 2-2V8z" />
					<polyline points="14 2 14 8 20 8" />
				{/if}
			</svg>

			<span class="tree-label" title={node.path}>{node.name}</span>

			{#if !node.isDirectory && fileSize > 10240}
				<span class="tree-size">{formatFileSize(fileSize)}</span>
			{/if}
		</div>

		{#if node.isDirectory && isExpanded}
			<div class="tree-children" role="group">
				{@render treeNodes(node.children, depth + 1)}
			</div>
		{/if}
	{/each}
{/snippet}

<div class="file-tree-panel" role="tree" aria-label="File tree">
	{@render treeNodes(nodes, 0)}
</div>

{#if contextMenu}
	<FileContextMenu
		x={contextMenu.x}
		y={contextMenu.y}
		fileName={contextMenu.node.name}
		ondownload={() => ondownloadfile(contextMenu!.node.path)}
		oncopypath={() => oncopypath(contextMenu!.node.path)}
		oncopycontent={() => oncopycontent(contextMenu!.node.path)}
		onclose={() => (contextMenu = null)}
	/>
{/if}

<style>
	.file-tree-panel {
		overflow-y: auto;
		overflow-x: hidden;
		height: 100%;
		padding: var(--space-1) 0;
		user-select: none;
	}

	.tree-item {
		display: flex;
		align-items: center;
		gap: var(--space-1);
		padding-top: 3px;
		padding-bottom: 3px;
		padding-right: var(--space-2);
		cursor: pointer;
		border-radius: var(--radius-sm);
		margin: 0 var(--space-0_5);
		font-size: var(--font-size-sm);
		color: var(--color-text-secondary);
		transition: background-color 0.1s ease;
	}

	.tree-item:hover {
		background: var(--color-state-hover-bg);
		color: var(--color-text-primary);
	}

	.tree-item.active {
		background: var(--color-accent-subtle-bg);
		color: var(--color-text-primary);
	}

	.tree-item:focus-visible {
		outline: 2px solid var(--color-accent-base);
		outline-offset: -2px;
	}

	.tree-chevron {
		flex-shrink: 0;
		color: var(--color-text-tertiary);
		transition: transform 0.15s ease;
	}

	.tree-chevron.expanded {
		transform: rotate(90deg);
	}

	.tree-icon-spacer {
		width: 12px;
		flex-shrink: 0;
	}

	.tree-icon {
		flex-shrink: 0;
		color: var(--color-text-tertiary);
	}

	.tree-item.active .tree-icon,
	.tree-item:hover .tree-icon {
		color: var(--color-text-secondary);
	}

	.tree-item.directory .tree-icon {
		color: var(--color-accent-base);
	}

	.tree-label {
		flex: 1;
		overflow: hidden;
		text-overflow: ellipsis;
		white-space: nowrap;
		line-height: 1.4;
	}

	.tree-size {
		flex-shrink: 0;
		font-size: var(--font-size-xs);
		color: var(--color-text-tertiary);
		margin-left: var(--space-1);
	}

	.tree-children {
		/* No additional styling — indentation handled by padding-left on items */
	}

	@media (prefers-reduced-motion: reduce) {
		.tree-chevron {
			transition: none;
		}

		.tree-item {
			transition: none;
		}
	}
</style>
