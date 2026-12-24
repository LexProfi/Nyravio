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
	import type { ThreadSummary } from '#lib/chat/types.ts';

	let {
		thread,
		position,
		onclose,
		onrename,
		ontogglepin,
		onshare,
		onexport,
		onsysteminstructions,
		onarchive,
		onmovetofolder,
		ondelete
	}: {
		thread: ThreadSummary;
		position: { x: number; y: number };
		onclose: () => void;
		onrename: () => void;
		ontogglepin: () => void;
		onshare: () => void;
		onexport: () => void;
		onsysteminstructions: () => void;
		onmovetofolder?: () => void;
		onarchive: () => void;
		ondelete: () => void;
	} = $props();

	let menuRef: HTMLDivElement | undefined = $state(undefined);
	let focusedIndex = $state(-1);

	const items = $derived([
		{ id: 'rename', label: 'Rename', action: onrename, destructive: false },
		{ id: 'pin', label: thread.pinned ? 'Unpin' : 'Pin', action: ontogglepin, destructive: false },
		{ id: 'share', label: 'Share', action: onshare, destructive: false },
		{ id: 'export', label: 'Export', action: onexport, destructive: false },
		{
			id: 'instructions',
			label: 'System instructions',
			action: onsysteminstructions,
			destructive: false
		},
		...(onmovetofolder
			? [{ id: 'folder', label: 'Move to folder', action: onmovetofolder, destructive: false }]
			: []),
		{ id: 'archive', label: 'Archive', action: onarchive, destructive: false },
		{ id: 'delete', label: 'Delete', action: ondelete, destructive: true }
	]);

	const clampedX = $derived(
		Math.min(position.x, (typeof window !== 'undefined' ? window.innerWidth : 800) - 180)
	);
	const clampedY = $derived(
		Math.min(position.y, (typeof window !== 'undefined' ? window.innerHeight : 600) - 200)
	);

	$effect(() => {
		// Escape must reach the menu as soon as its trigger reports it open.
		const firstItem = menuRef?.querySelector<HTMLElement>('[role="menuitem"]');
		if (firstItem) {
			firstItem.focus();
			focusedIndex = 0;
		} else {
			menuRef?.focus();
		}
	});

	$effect(() => {
		function handleClickOutside(e: MouseEvent) {
			if (menuRef && !menuRef.contains(e.target as Node)) {
				onclose();
			}
		}
		document.addEventListener('mousedown', handleClickOutside);
		return () => document.removeEventListener('mousedown', handleClickOutside);
	});

	function handleKeydown(e: KeyboardEvent) {
		switch (e.key) {
			case 'Escape':
				e.preventDefault();
				onclose();
				break;
			case 'ArrowDown':
				e.preventDefault();
				focusedIndex = (focusedIndex + 1) % items.length;
				break;
			case 'ArrowUp':
				e.preventDefault();
				focusedIndex = focusedIndex <= 0 ? items.length - 1 : focusedIndex - 1;
				break;
			case 'Enter':
				e.preventDefault();
				if (focusedIndex >= 0 && focusedIndex < items.length) {
					items[focusedIndex].action();
					onclose();
				}
				break;
		}
	}

	function handleItemClick(action: () => void) {
		action();
		onclose();
	}
</script>

<div
	class="context-menu"
	role="menu"
	aria-label="Thread actions"
	tabindex="-1"
	bind:this={menuRef}
	onkeydown={handleKeydown}
	style:left="{clampedX}px"
	style:top="{clampedY}px"
>
	{#each items as item, i (item.id)}
		<button
			type="button"
			class="menu-item"
			class:destructive={item.destructive}
			class:focused={i === focusedIndex}
			role="menuitem"
			tabindex="-1"
			onclick={() => handleItemClick(item.action)}
			onmouseenter={() => (focusedIndex = i)}
		>
			<svg
				class="menu-icon"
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
				{#if item.id === 'rename'}
					<path d="M17 3a2.85 2.83 0 1 1 4 4L7.5 20.5 2 22l1.5-5.5Z" />
				{:else if item.id === 'pin'}
					<path d="M12 17v5" /><path
						d="M9 10.76a2 2 0 0 1-1.11 1.79l-1.78.9A2 2 0 0 0 5 15.24V17h14v-1.76a2 2 0 0 0-1.11-1.79l-1.78-.9A2 2 0 0 1 15 10.76V5a2 2 0 0 0-2-2h-2a2 2 0 0 0-2 2v5.76Z"
					/>
				{:else if item.id === 'share'}
					<path d="M4 12v8a2 2 0 0 0 2 2h12a2 2 0 0 0 2-2v-8" /><polyline
						points="16 6 12 2 8 6"
					/><line x1="12" y1="2" x2="12" y2="15" />
				{:else if item.id === 'export'}
					<path d="M21 15v4a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2v-4" /><polyline
						points="7 10 12 15 17 10"
					/><line x1="12" y1="15" x2="12" y2="3" />
				{:else if item.id === 'instructions'}
					<path d="M14 2H6a2 2 0 0 0-2 2v16a2 2 0 0 0 2 2h12a2 2 0 0 0 2-2V8z" /><polyline
						points="14 2 14 8 20 8"
					/><line x1="16" y1="13" x2="8" y2="13" /><line x1="16" y1="17" x2="8" y2="17" /><polyline
						points="10 9 9 9 8 9"
					/>
				{:else if item.id === 'folder'}
					<path
						d="M3 7V5a2 2 0 0 1 2-2h5l3 3h6a2 2 0 0 1 2 2v10a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2V7Z"
					/>
					<path d="M8 13h8m-3-3 3 3-3 3" />
				{:else if item.id === 'archive'}
					<rect width="20" height="5" x="2" y="3" rx="1" /><path
						d="M4 8v11a2 2 0 0 0 2 2h12a2 2 0 0 0 2-2V8"
					/><path d="M10 12h4" />
				{:else if item.id === 'delete'}
					<path d="M3 6h18" /><path d="M19 6v14c0 1-1 2-2 2H7c-1 0-2-1-2-2V6" /><path
						d="M8 6V4c0-1 1-2 2-2h4c1 0 2 1 2 2v2"
					/>
				{/if}
			</svg>
			<span class="menu-label">{item.label}</span>
		</button>
	{/each}
</div>

<style>
	.context-menu {
		position: fixed;
		min-width: 160px;
		background: var(--color-surface-elevated);
		border: 1px solid var(--color-border-subtle);
		border-radius: var(--radius-md);
		box-shadow: var(--shadow-lg);
		z-index: var(--z-dropdown);
		padding: var(--space-1);
		display: flex;
		flex-direction: column;
	}

	.context-menu:focus {
		outline: none;
	}

	.menu-item {
		display: flex;
		align-items: center;
		gap: var(--space-2);
		padding: var(--space-2) var(--space-3);
		border: none;
		background: none;
		font-family: var(--font-sans);
		font-size: var(--font-size-sm);
		color: var(--color-text-primary);
		cursor: pointer;
		border-radius: var(--radius-sm);
		min-height: var(--space-8);
		width: 100%;
		text-align: left;
		transition: background-color var(--duration-fast) var(--ease-out);
	}

	.menu-item:hover,
	.menu-item.focused {
		background: var(--color-state-hover-bg);
	}

	.menu-item.destructive {
		color: var(--color-interactive-destructive);
	}

	.menu-item:focus-visible {
		outline: 2px solid var(--color-border-focus);
		outline-offset: -2px;
	}

	.menu-icon {
		flex-shrink: 0;
		color: var(--color-text-tertiary);
	}

	.menu-item.destructive .menu-icon {
		color: var(--color-interactive-destructive);
	}

	.menu-label {
		flex: 1;
	}

	@media (prefers-reduced-motion: reduce) {
		.menu-item {
			transition: none;
		}
	}
</style>
