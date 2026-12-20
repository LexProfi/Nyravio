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
	import { getFileIconKind } from '#lib/artifact/file-tree-utils.ts';

	let {
		tabs,
		activeTabPath = null,
		onselect,
		onclose
	}: {
		tabs: Array<{ path: string; name: string; isDirty?: boolean }>;
		activeTabPath: string | null;
		onselect: (path: string) => void;
		onclose: (path: string) => void;
	} = $props();

	let showOverflow = $state(false);
	let overflowRef: HTMLDivElement | undefined = $state(undefined);

	function handleTabKeydown(e: KeyboardEvent) {
		if (e.key === 'ArrowRight' || e.key === 'ArrowLeft') {
			e.preventDefault();
			const currentIndex = tabs.findIndex((t) => t.path === activeTabPath);
			if (currentIndex < 0) return;
			const dir = e.key === 'ArrowRight' ? 1 : -1;
			const next = (currentIndex + dir + tabs.length) % tabs.length;
			onselect(tabs[next].path);
		}
	}

	function handleCloseClick(e: MouseEvent, path: string) {
		e.stopPropagation();
		onclose(path);
	}

	function toggleOverflow() {
		showOverflow = !showOverflow;
	}

	function handleOverflowSelect(path: string) {
		onselect(path);
		showOverflow = false;
	}

	$effect(() => {
		if (!showOverflow) return;
		function handleOutsideClick(e: MouseEvent) {
			if (overflowRef && !overflowRef.contains(e.target as Node)) {
				showOverflow = false;
			}
		}
		document.addEventListener('mousedown', handleOutsideClick);
		return () => document.removeEventListener('mousedown', handleOutsideClick);
	});
</script>

<!-- svelte-ignore a11y_interactive_supports_focus -->
<div class="file-tabs" role="tablist" aria-label="Open files" onkeydown={handleTabKeydown}>
	<div class="tabs-scroll">
		{#each tabs as tab (tab.path)}
			{@const isActive = tab.path === activeTabPath}
			{@const iconKind = getFileIconKind(tab.path)}
			<div
				role="tab"
				class="file-tab"
				class:active={isActive}
				aria-selected={isActive}
				tabindex={isActive ? 0 : -1}
				title={tab.path}
				onclick={() => onselect(tab.path)}
				onkeydown={(e) => {
					if (e.key === 'Enter' || e.key === ' ') {
						e.preventDefault();
						onselect(tab.path);
					}
				}}
			>
				<svg
					class="tab-icon"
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
					{#if iconKind === 'code' || iconKind === 'markup'}
						<polyline points="16 18 22 12 16 6" />
						<polyline points="8 6 2 12 8 18" />
					{:else if iconKind === 'style'}
						<rect x="3" y="3" width="18" height="18" rx="2" ry="2" />
						<line x1="3" y1="9" x2="21" y2="9" />
						<line x1="9" y1="21" x2="9" y2="9" />
					{:else if iconKind === 'config'}
						<circle cx="12" cy="12" r="3" />
						<path
							d="M19.4 15a1.65 1.65 0 0 0 .33 1.82l.06.06a2 2 0 0 1 0 2.83 2 2 0 0 1-2.83 0l-.06-.06a1.65 1.65 0 0 0-1.82-.33 1.65 1.65 0 0 0-1 1.51V21a2 2 0 0 1-4 0v-.09A1.65 1.65 0 0 0 9 19.4"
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
					{:else}
						<path d="M14 2H6a2 2 0 0 0-2 2v16a2 2 0 0 0 2 2h12a2 2 0 0 0 2-2V8z" />
						<polyline points="14 2 14 8 20 8" />
					{/if}
				</svg>

				<span class="tab-name">{tab.name}</span>

				{#if tab.isDirty}
					<span class="dirty-dot" aria-label="Unsaved changes"></span>
				{/if}

				<button
					type="button"
					class="tab-close"
					aria-label="Close {tab.name}"
					onclick={(e) => handleCloseClick(e, tab.path)}
				>
					<svg
						width="10"
						height="10"
						viewBox="0 0 24 24"
						fill="none"
						stroke="currentColor"
						stroke-width="2.5"
						stroke-linecap="round"
						stroke-linejoin="round"
						aria-hidden="true"
					>
						<line x1="18" y1="6" x2="6" y2="18" />
						<line x1="6" y1="6" x2="18" y2="18" />
					</svg>
				</button>
			</div>
		{/each}
	</div>

	{#if tabs.length > 5}
		<div class="overflow-container" bind:this={overflowRef}>
			<button
				type="button"
				class="overflow-trigger"
				aria-label="Show all open files"
				aria-expanded={showOverflow}
				onclick={toggleOverflow}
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
					<circle cx="12" cy="12" r="1" />
					<circle cx="19" cy="12" r="1" />
					<circle cx="5" cy="12" r="1" />
				</svg>
			</button>

			{#if showOverflow}
				<div class="overflow-dropdown" role="menu" aria-label="Open files list">
					{#each tabs as tab (tab.path)}
						<button
							type="button"
							role="menuitem"
							class="overflow-item"
							class:active={tab.path === activeTabPath}
							onclick={() => handleOverflowSelect(tab.path)}
						>
							<span class="overflow-name">{tab.name}</span>
							<span class="overflow-path">{tab.path}</span>
						</button>
					{/each}
				</div>
			{/if}
		</div>
	{/if}
</div>

<style>
	.file-tabs {
		display: flex;
		align-items: stretch;
		border-bottom: 1px solid var(--color-border-subtle);
		background: var(--color-surface);
		min-height: 34px;
	}

	.tabs-scroll {
		display: flex;
		flex: 1;
		min-width: 0;
		flex-wrap: wrap;
		max-height: min(12rem, 25vh);
		overflow-y: auto;
		scrollbar-width: thin;
	}
	.file-tab {
		display: flex;
		align-items: center;
		gap: var(--space-1);
		padding: var(--space-1) var(--space-2);
		padding-right: var(--space-1);
		border: none;
		border-right: 1px solid var(--color-border-subtle);
		border-bottom: 2px solid transparent;
		background: none;
		color: var(--color-text-secondary);
		font-size: var(--font-size-xs);
		font-family: inherit;
		cursor: pointer;
		white-space: nowrap;
		flex-shrink: 0;
		max-width: min(10rem, 100%);
		transition: background-color 0.1s ease;
	}

	.file-tab:hover {
		background: var(--color-state-hover-bg);
		color: var(--color-text-primary);
	}

	.file-tab.active {
		border-bottom-color: var(--color-accent-base);
		background: var(--color-accent-subtle-bg);
		color: var(--color-text-primary);
	}

	.file-tab:focus-visible {
		outline: 2px solid var(--color-accent-base);
		outline-offset: -2px;
	}

	.tab-icon {
		flex-shrink: 0;
		color: var(--color-text-tertiary);
	}

	.file-tab.active .tab-icon {
		color: var(--color-text-secondary);
	}

	.tab-name {
		overflow: hidden;
		text-overflow: ellipsis;
	}

	.dirty-dot {
		width: 6px;
		height: 6px;
		border-radius: 50%;
		background: var(--color-feedback-warning-icon);
		flex-shrink: 0;
	}

	.tab-close {
		display: flex;
		align-items: center;
		justify-content: center;
		width: 18px;
		height: 18px;
		border: none;
		border-radius: var(--radius-sm);
		background: none;
		color: var(--color-text-tertiary);
		cursor: pointer;
		flex-shrink: 0;
		opacity: 0;
		transition:
			opacity 0.1s ease,
			background-color 0.1s ease;
	}

	.file-tab:hover .tab-close,
	.file-tab.active .tab-close {
		opacity: 1;
	}

	.tab-close:hover {
		background: var(--color-state-hover-bg);
		color: var(--color-text-primary);
	}

	.overflow-container {
		position: relative;
		flex-shrink: 0;
		display: flex;
		align-items: center;
		border-left: 1px solid var(--color-border-subtle);
	}

	.overflow-trigger {
		display: flex;
		align-items: center;
		justify-content: center;
		width: 34px;
		height: 100%;
		border: none;
		background: none;
		color: var(--color-text-tertiary);
		cursor: pointer;
	}

	.overflow-trigger:hover {
		background: var(--color-state-hover-bg);
		color: var(--color-text-primary);
	}

	.overflow-dropdown {
		position: absolute;
		top: 100%;
		right: 0;
		z-index: var(--z-dropdown, 100);
		background: var(--color-surface-elevated);
		border: 1px solid var(--color-border-subtle);
		border-radius: var(--radius-md);
		box-shadow: var(--shadow-lg);
		padding: var(--space-1) 0;
		min-width: 200px;
		max-width: 320px;
		max-height: 300px;
		overflow-y: auto;
	}

	.overflow-item {
		display: flex;
		flex-direction: column;
		width: 100%;
		padding: var(--space-1) var(--space-3);
		border: none;
		background: none;
		text-align: left;
		cursor: pointer;
		font-family: inherit;
		transition: background-color 0.1s ease;
	}

	.overflow-item:hover {
		background: var(--color-state-hover-bg);
	}

	.overflow-item.active {
		background: var(--color-accent-subtle-bg);
	}

	.overflow-name {
		font-size: var(--font-size-sm);
		color: var(--color-text-primary);
	}

	.overflow-path {
		font-size: var(--font-size-xs);
		color: var(--color-text-tertiary);
		overflow: hidden;
		text-overflow: ellipsis;
		white-space: nowrap;
	}

	@media (prefers-reduced-motion: reduce) {
		.file-tab,
		.tab-close,
		.overflow-item {
			transition: none;
		}
	}
</style>
