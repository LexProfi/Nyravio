<script lang="ts" module>
	interface ItemGroup {
		label: string | null;
		items: PaletteItem[];
	}

	function groupItems(items: PaletteItem[]): ItemGroup[] {
		const groups: ItemGroup[] = [];
		let currentLabel: string | null | undefined = undefined;

		for (const item of items) {
			const label = item.category ?? null;
			if (label !== currentLabel) {
				groups.push({ label, items: [item] });
				currentLabel = label;
			} else {
				groups[groups.length - 1].items.push(item);
			}
		}
		return groups;
	}

	function getFlatIndex(groups: ItemGroup[], groupIdx: number, itemIdx: number): number {
		let idx = 0;
		for (let g = 0; g < groupIdx; g++) {
			idx += groups[g].items.length;
		}
		return idx + itemIdx;
	}
</script>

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
	import { fade, fly } from 'svelte/transition';
	import { goto } from '$app/navigation';
	import { reducedMotionStore } from '#lib/stores/reducedMotion.svelte.ts';
	import { commandStore } from '#lib/palette/commands.svelte.ts';
	import { paletteHistoryStore } from '#lib/palette/history.svelte.ts';
	import { fuzzyFilter } from '#lib/palette/fuzzy.ts';
	import { chatStore } from '#lib/chat/store.svelte.ts';
	import { formatKeyCombo } from '#lib/shortcuts/platform.ts';
	import { shortcutStore } from '#lib/shortcuts/registry.svelte.ts';
	import type {
		PaletteMode,
		PaletteCommand,
		PaletteItem,
		NavigationDestination
	} from '#lib/palette/types.ts';

	let {
		open,
		onclose
	}: {
		open: boolean;
		onclose: () => void;
	} = $props();

	let inputRef: HTMLInputElement | undefined = $state(undefined);
	let listRef: HTMLDivElement | undefined = $state(undefined);
	let rawQuery = $state('');
	let selectedIndex = $state(0);
	let previouslyFocused: Element | null = $state(null);

	const transitionDuration = $derived(reducedMotionStore.active ? 0 : 150);

	const mode: PaletteMode = $derived.by(() => {
		if (rawQuery.startsWith('>')) return 'command';
		if (rawQuery.startsWith('@')) return 'navigation';
		return 'search';
	});

	const effectiveQuery = $derived.by(() => {
		if (mode === 'command') return rawQuery.slice(1).trim();
		if (mode === 'navigation') return rawQuery.slice(1).trim();
		return rawQuery.trim();
	});

	const modeLabel = $derived.by(() => {
		if (mode === 'command') return 'Commands';
		if (mode === 'navigation') return 'Go to...';
		return 'Search';
	});

	const openPaletteBinding = $derived(shortcutStore.getBinding('open-palette'));
	const openPaletteHint = $derived(openPaletteBinding ? formatKeyCombo(openPaletteBinding) : '');

	const navigationDestinations: NavigationDestination[] = $derived.by(() => {
		const destinations: NavigationDestination[] = [
			{ id: 'nav-home', label: 'Home', path: '/', group: 'page' },
			{ id: 'nav-settings', label: 'Settings', path: '/settings', group: 'page' }
		];
		for (const thread of chatStore.threads) {
			destinations.push({
				id: `nav-thread-${thread.id}`,
				label: thread.title ?? 'Untitled conversation',
				path: `/chat/${thread.id}`,
				group: 'conversation'
			});
		}
		return destinations;
	});

	const items: PaletteItem[] = $derived.by(() => {
		if (mode === 'command') {
			const commands = commandStore.commands;
			const filtered = effectiveQuery
				? fuzzyFilter(
						commands,
						effectiveQuery,
						(c) => c.label,
						(c) => c.keywords ?? []
					)
				: commands.slice();

			return filtered.map((cmd): PaletteItem => ({
				id: cmd.id,
				label: cmd.label,
				type: 'command',
				category: commandStore.categoryLabels[cmd.category],
				action: () => executeCommand(cmd)
			}));
		}

		if (mode === 'navigation') {
			const filtered = effectiveQuery
				? fuzzyFilter(navigationDestinations, effectiveQuery, (d) => d.label)
				: navigationDestinations;

			return filtered.map((dest): PaletteItem => ({
				id: dest.id,
				label: dest.label,
				type: 'navigation',
				category: dest.group === 'page' ? 'Pages' : 'Conversations',
				action: () => executeNavigation(dest)
			}));
		}

		if (effectiveQuery.length === 0) {
			const recent = paletteHistoryStore.recentItems;
			if (recent.length > 0) {
				return recent.map((entry): PaletteItem => ({
					id: `recent-${entry.id}`,
					label: entry.label,
					type: 'recent',
					category: 'Recent',
					action: () => executeRecent(entry.id, entry.type)
				}));
			}
			const history = paletteHistoryStore.searchHistory;
			if (history.length > 0) {
				return history.map((query): PaletteItem => ({
					id: `history-${query}`,
					label: query,
					type: 'recent',
					category: 'Recent searches',
					action: () => {
						rawQuery = query;
					}
				}));
			}
			return [];
		}

		const threads = chatStore.threads.filter(
			(t) => t.title && t.title.toLowerCase().includes(effectiveQuery.toLowerCase())
		);
		return threads.map((t): PaletteItem => ({
			id: `search-${t.id}`,
			label: t.title ?? 'Untitled conversation',
			type: 'search',
			meta: formatDate(t.updatedAt),
			action: () => executeSearchResult(t.id, t.title ?? 'Untitled conversation')
		}));
	});

	const resultCount = $derived(items.length);

	$effect(() => {
		if (open) {
			previouslyFocused = document.activeElement;
			rawQuery = '';
			selectedIndex = 0;
			requestAnimationFrame(() => {
				inputRef?.focus();
			});
		} else if (previouslyFocused) {
			(previouslyFocused as HTMLElement).focus?.();
			previouslyFocused = null;
		}
	});

	$effect(() => {
		void items;
		selectedIndex = 0;
	});

	$effect(() => {
		if (!open) return;

		function handleKeydown(e: KeyboardEvent) {
			if (e.key === 'Escape') {
				e.preventDefault();
				e.stopPropagation();
				onclose();
				return;
			}

			if (e.key.toLowerCase() === 'k' && (e.metaKey || e.ctrlKey) && !e.shiftKey && !e.altKey) {
				e.preventDefault();
				e.stopPropagation();
				onclose();
				return;
			}

			if (e.key === 'ArrowDown') {
				e.preventDefault();
				if (items.length > 0) {
					selectedIndex = (selectedIndex + 1) % items.length;
					scrollSelectedIntoView();
				}
				return;
			}

			if (e.key === 'ArrowUp') {
				e.preventDefault();
				if (items.length > 0) {
					selectedIndex = (selectedIndex - 1 + items.length) % items.length;
					scrollSelectedIntoView();
				}
				return;
			}

			if (e.key === 'Enter') {
				e.preventDefault();
				if (items.length > 0 && selectedIndex < items.length) {
					items[selectedIndex].action();
				}
				return;
			}

			if (e.key === 'Tab') {
				e.preventDefault();
				e.stopPropagation();
				cycleMode(e.shiftKey);
				return;
			}
		}

		document.addEventListener('keydown', handleKeydown, true);
		return () => document.removeEventListener('keydown', handleKeydown, true);
	});

	function cycleMode(reverse: boolean) {
		const modes: PaletteMode[] = ['search', 'command', 'navigation'];
		const currentIdx = modes.indexOf(mode);
		const nextIdx = reverse
			? (currentIdx - 1 + modes.length) % modes.length
			: (currentIdx + 1) % modes.length;
		const nextMode = modes[nextIdx];

		if (nextMode === 'command') rawQuery = '>';
		else if (nextMode === 'navigation') rawQuery = '@';
		else rawQuery = '';

		selectedIndex = 0;
	}

	function scrollSelectedIntoView() {
		requestAnimationFrame(() => {
			const el = listRef?.querySelector(`[data-index="${selectedIndex}"]`);
			el?.scrollIntoView({ block: 'nearest' });
		});
	}

	function executeCommand(cmd: PaletteCommand) {
		paletteHistoryStore.addRecent({ type: 'command', id: cmd.id, label: cmd.label });
		onclose();
		cmd.execute();
	}

	function executeNavigation(dest: NavigationDestination) {
		paletteHistoryStore.addRecent({ type: 'navigation', id: dest.id, label: dest.label });
		onclose();
		goto(dest.path);
	}

	function executeSearchResult(threadId: string, title: string) {
		if (effectiveQuery.length > 0) {
			paletteHistoryStore.addSearchQuery(effectiveQuery);
		}
		paletteHistoryStore.addRecent({ type: 'search', id: threadId, label: title });
		onclose();
		goto(`/chat/${threadId}`);
	}

	function executeRecent(id: string, type: string) {
		onclose();
		if (type === 'command') {
			commandStore.execute(id);
		} else {
			const dest = navigationDestinations.find((d) => d.id === id);
			if (dest) {
				goto(dest.path);
			} else {
				goto(`/chat/${id}`);
			}
		}
	}

	function formatDate(iso: string): string {
		try {
			const d = new Date(iso);
			const now = new Date();
			const diff = now.getTime() - d.getTime();
			const days = Math.floor(diff / 86_400_000);
			if (days === 0) return 'Today';
			if (days === 1) return 'Yesterday';
			if (days < 7) return `${days}d ago`;
			return d.toLocaleDateString();
		} catch {
			return '';
		}
	}

	function handleInputKeydown(e: KeyboardEvent) {
		if (
			(e.key === 'Backspace' && rawQuery === '>') ||
			(e.key === 'Backspace' && rawQuery === '@')
		) {
			e.preventDefault();
			rawQuery = '';
		}
	}
</script>

{#if open}
	<div
		class="palette-backdrop"
		onclick={onclose}
		role="presentation"
		transition:fade={{ duration: transitionDuration }}
	></div>
	<div
		class="palette-container"
		role="dialog"
		aria-modal="true"
		aria-label="Command palette"
		tabindex="-1"
		transition:fly={{ y: -8, duration: transitionDuration }}
	>
		<div class="palette-input-row">
			<span class="palette-mode-badge">{modeLabel}</span>
			<input
				type="text"
				class="palette-input"
				placeholder={mode === 'command'
					? 'Type a command...'
					: mode === 'navigation'
						? 'Go to...'
						: 'Search conversations...'}
				bind:this={inputRef}
				bind:value={rawQuery}
				onkeydown={handleInputKeydown}
				aria-label="Palette input"
				aria-controls="palette-results"
				aria-activedescendant={items.length > 0 ? `palette-item-${selectedIndex}` : undefined}
				autocomplete="off"
				spellcheck="false"
			/>
			<kbd class="palette-hint">{openPaletteHint || 'Esc'}</kbd>
		</div>

		<div class="palette-tabs" role="toolbar" aria-label="Palette modes">
			<button
				class="palette-tab"
				class:palette-tab-active={mode === 'search'}
				aria-pressed={mode === 'search'}
				onclick={() => {
					rawQuery = '';
				}}
				tabindex={-1}>Search</button
			>
			<button
				class="palette-tab"
				class:palette-tab-active={mode === 'command'}
				aria-pressed={mode === 'command'}
				onclick={() => {
					rawQuery = '>';
				}}
				tabindex={-1}>Commands</button
			>
			<button
				class="palette-tab"
				class:palette-tab-active={mode === 'navigation'}
				aria-pressed={mode === 'navigation'}
				onclick={() => {
					rawQuery = '@';
				}}
				tabindex={-1}>Navigate</button
			>
		</div>

		<div class="sr-only" role="status" aria-live="polite" aria-atomic="true">
			{#if effectiveQuery.length > 0}
				{resultCount === 0
					? 'No results found'
					: `${resultCount} result${resultCount === 1 ? '' : 's'} found`}
			{/if}
		</div>

		<div class="palette-results" id="palette-results" bind:this={listRef} role="listbox">
			{#if items.length === 0}
				<div class="palette-empty">
					{#if effectiveQuery.length > 0}
						No results for &ldquo;{effectiveQuery}&rdquo;
					{:else if mode === 'search'}
						Type to search conversations
					{:else if mode === 'command'}
						No commands available
					{:else}
						No destinations available
					{/if}
				</div>
			{:else}
				{@const groups = groupItems(items)}
				{#each groups as group, gi (group.items[0].id)}
					{#if group.label}
						<div class="palette-group-label">{group.label}</div>
					{/if}
					{#each group.items as item, ii (item.id)}
						{@const flatIndex = getFlatIndex(groups, gi, ii)}
						<div
							id="palette-item-{flatIndex}"
							class="palette-item"
							class:palette-item-selected={flatIndex === selectedIndex}
							data-index={flatIndex}
							role="option"
							tabindex="-1"
							aria-selected={flatIndex === selectedIndex}
							onmouseenter={() => {
								selectedIndex = flatIndex;
							}}
							onclick={() => {
								item.action();
							}}
							onkeydown={(e) => {
								if (e.key === 'Enter') item.action();
							}}
						>
							<span class="palette-item-label">{item.label}</span>
							{#if item.meta}
								<span class="palette-item-meta">{item.meta}</span>
							{/if}
						</div>
					{/each}
				{/each}
			{/if}
		</div>

		<div class="palette-footer">
			<span class="palette-footer-hint">
				<kbd class="palette-key">↑↓</kbd> navigate
				<kbd class="palette-key">↵</kbd> select
				<kbd class="palette-key">Tab</kbd> switch mode
				<kbd class="palette-key">Esc</kbd> close
			</span>
		</div>
	</div>
{/if}

<style>
	.palette-backdrop {
		position: fixed;
		inset: 0;
		background-color: var(--color-overlay);
		z-index: var(--z-modal);
		backdrop-filter: blur(var(--blur-sm));
	}

	.palette-container {
		position: fixed;
		top: 20vh;
		left: 50%;
		transform: translateX(-50%);
		width: calc(100% - var(--space-8));
		max-width: 640px;
		max-height: 60vh;
		background: var(--color-surface-elevated);
		border-radius: var(--radius-lg);
		box-shadow: var(--shadow-lg);
		z-index: calc(var(--z-modal) + 1);
		display: flex;
		flex-direction: column;
		overflow: hidden;
	}

	.palette-input-row {
		display: flex;
		align-items: center;
		gap: var(--space-2);
		padding: var(--space-3) var(--space-4);
		border-bottom: 1px solid var(--color-border-subtle);
	}

	.palette-mode-badge {
		font-size: var(--font-size-xs);
		font-weight: var(--font-weight-semibold);
		color: var(--color-accent);
		background: var(--color-accent-subtle-bg);
		padding: var(--space-0_5) var(--space-2);
		border-radius: var(--radius-sm);
		white-space: nowrap;
		flex-shrink: 0;
	}

	.palette-input {
		flex: 1;
		min-width: 0;
		padding: var(--space-2) 0;
		background: none;
		border: none;
		font-family: var(--font-sans);
		font-size: var(--font-size-base);
		color: var(--color-text-primary);
		outline: none;
	}

	.palette-input::placeholder {
		color: var(--color-text-tertiary);
	}

	.palette-hint {
		font-family: var(--font-mono);
		font-size: var(--font-size-xs);
		color: var(--color-text-tertiary);
		background: var(--color-surface-sunken);
		padding: var(--space-0_5) var(--space-1_5);
		border-radius: var(--radius-sm);
		border: 1px solid var(--color-border-subtle);
		white-space: nowrap;
		flex-shrink: 0;
	}

	.palette-tabs {
		display: flex;
		gap: 0;
		padding: 0 var(--space-4);
		border-bottom: 1px solid var(--color-border-subtle);
	}

	.palette-tab {
		padding: var(--space-2) var(--space-3);
		font-size: var(--font-size-xs);
		font-weight: var(--font-weight-medium);
		color: var(--color-text-tertiary);
		background: none;
		border: none;
		border-bottom: 2px solid transparent;
		cursor: pointer;
		transition: color var(--duration-fast) var(--ease-out);
	}

	.palette-tab:hover {
		color: var(--color-text-secondary);
	}

	.palette-tab-active {
		color: var(--color-text-primary);
		border-bottom-color: var(--color-accent);
	}

	.palette-results {
		flex: 1;
		overflow-y: auto;
		padding: var(--space-2) 0;
	}

	.palette-group-label {
		font-size: var(--font-size-xs);
		font-weight: var(--font-weight-semibold);
		color: var(--color-text-tertiary);
		text-transform: uppercase;
		letter-spacing: var(--tracking-wide);
		padding: var(--space-2) var(--space-4) var(--space-1);
	}

	.palette-item {
		display: flex;
		align-items: center;
		justify-content: space-between;
		padding: var(--space-2) var(--space-4);
		cursor: pointer;
		min-height: var(--space-10);
	}

	.palette-item:hover,
	.palette-item-selected {
		background-color: var(--color-state-hover-bg);
	}

	.palette-item-label {
		font-size: var(--font-size-sm);
		color: var(--color-text-primary);
		white-space: nowrap;
		overflow: hidden;
		text-overflow: ellipsis;
		min-width: 0;
	}

	.palette-item-meta {
		font-size: var(--font-size-xs);
		color: var(--color-text-tertiary);
		white-space: nowrap;
		flex-shrink: 0;
		margin-left: var(--space-3);
	}

	.palette-empty {
		padding: var(--space-6) var(--space-4);
		text-align: center;
		font-size: var(--font-size-sm);
		color: var(--color-text-tertiary);
	}

	.palette-footer {
		display: flex;
		align-items: center;
		justify-content: center;
		padding: var(--space-2) var(--space-4);
		border-top: 1px solid var(--color-border-subtle);
	}

	.palette-footer-hint {
		display: flex;
		align-items: center;
		gap: var(--space-2);
		font-size: var(--font-size-xs);
		color: var(--color-text-tertiary);
	}

	.palette-key {
		font-family: var(--font-mono);
		font-size: var(--font-size-xs);
		color: var(--color-text-secondary);
		background: var(--color-surface-sunken);
		padding: 0 var(--space-1);
		border-radius: var(--radius-sm);
		border: 1px solid var(--color-border-subtle);
	}

	.sr-only {
		position: absolute;
		width: 1px;
		height: 1px;
		padding: 0;
		margin: -1px;
		overflow: hidden;
		clip: rect(0, 0, 0, 0);
		white-space: nowrap;
		border: 0;
	}

	@media (prefers-reduced-motion: reduce) {
		.palette-tab {
			transition: none;
		}
	}
</style>
