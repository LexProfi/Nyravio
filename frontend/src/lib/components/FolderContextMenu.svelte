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
	let {
		folderDepth,
		position,
		onclose,
		onrename,
		onnewsubfolder,
		ondelete
	}: {
		folderId?: string;
		folderDepth: number;
		position: { x: number; y: number };
		onclose: () => void;
		onrename: () => void;
		onnewsubfolder: () => void;
		ondelete: () => void;
	} = $props();

	let menuRef: HTMLDivElement | undefined = $state(undefined);
	let focusedIndex = $state(-1);

	const subfolderDisabled = $derived(folderDepth >= 4);

	const items = $derived([
		{ id: 'rename', label: 'Rename', action: onrename, destructive: false, disabled: false },
		{
			id: 'subfolder',
			label: 'New subfolder',
			action: onnewsubfolder,
			destructive: false,
			disabled: subfolderDisabled
		},
		{ id: 'delete', label: 'Delete', action: ondelete, destructive: true, disabled: false }
	]);

	const clampedX = $derived(
		Math.min(position.x, (typeof window !== 'undefined' ? window.innerWidth : 800) - 180)
	);
	const clampedY = $derived(
		Math.min(position.y, (typeof window !== 'undefined' ? window.innerHeight : 600) - 160)
	);

	$effect(() => {
		requestAnimationFrame(() => {
			const firstItem = menuRef?.querySelector<HTMLElement>('[role="menuitem"]');
			if (firstItem) {
				firstItem.focus();
				focusedIndex = 0;
			} else {
				menuRef?.focus();
			}
		});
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
					const item = items[focusedIndex];
					if (!item.disabled) {
						item.action();
						onclose();
					}
				}
				break;
		}
	}

	function handleItemClick(item: (typeof items)[number]) {
		if (item.disabled) return;
		item.action();
		onclose();
	}
</script>

<div
	class="context-menu"
	role="menu"
	aria-label="Folder actions"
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
			class:disabled={item.disabled}
			role="menuitem"
			tabindex="-1"
			aria-disabled={item.disabled}
			onclick={() => handleItemClick(item)}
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
				{:else if item.id === 'subfolder'}
					<path
						d="M12 10v6M9 13h6M20 20a2 2 0 0 0 2-2V8a2 2 0 0 0-2-2h-7.9a2 2 0 0 1-1.69-.9L9.6 3.9A2 2 0 0 0 7.93 3H4a2 2 0 0 0-2 2v13a2 2 0 0 0 2 2Z"
					/>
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

	.menu-item.disabled {
		color: var(--color-text-disabled);
		cursor: not-allowed;
	}

	.menu-item.disabled:hover,
	.menu-item.disabled.focused {
		background: none;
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

	.menu-item.disabled .menu-icon {
		color: var(--color-text-disabled);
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
