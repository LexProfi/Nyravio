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

	let {
		x,
		y,
		fileName,
		ondownload,
		oncopypath,
		oncopycontent,
		onclose
	}: {
		x: number;
		y: number;
		fileName: string;
		ondownload: () => void;
		oncopypath: () => void;
		oncopycontent: () => void;
		onclose: () => void;
	} = $props();

	let menuRef: HTMLDivElement | undefined = $state(undefined);
	let focusedIndex = $state(0);

	const items = $derived([
		{ label: 'Download', action: ondownload },
		{ label: 'Copy path', action: oncopypath },
		{ label: 'Copy content', action: oncopycontent }
	]);

	const clampedX = $derived(Math.min(x, window.innerWidth - 180));
	const clampedY = $derived(Math.min(y, window.innerHeight - 140));

	onMount(() => {
		requestAnimationFrame(() => {
			const first = menuRef?.querySelector<HTMLButtonElement>('[role="menuitem"]');
			first?.focus();
		});

		function handleOutsideClick(e: MouseEvent) {
			if (menuRef && !menuRef.contains(e.target as Node)) {
				onclose();
			}
		}

		document.addEventListener('mousedown', handleOutsideClick);
		return () => document.removeEventListener('mousedown', handleOutsideClick);
	});

	function handleKeydown(e: KeyboardEvent) {
		if (e.key === 'Escape') {
			e.preventDefault();
			onclose();
		} else if (e.key === 'ArrowDown') {
			e.preventDefault();
			focusedIndex = (focusedIndex + 1) % items.length;
		} else if (e.key === 'ArrowUp') {
			e.preventDefault();
			focusedIndex = (focusedIndex - 1 + items.length) % items.length;
		} else if (e.key === 'Enter') {
			e.preventDefault();
			items[focusedIndex].action();
			onclose();
		}
	}
</script>

<div
	class="file-context-menu"
	role="menu"
	aria-label="File actions for {fileName}"
	tabindex="-1"
	bind:this={menuRef}
	onkeydown={handleKeydown}
	style:left="{clampedX}px"
	style:top="{clampedY}px"
>
	{#each items as item, i (item.label)}
		<button
			type="button"
			role="menuitem"
			tabindex="-1"
			class="menu-item"
			class:focused={i === focusedIndex}
			onclick={() => {
				item.action();
				onclose();
			}}
			onmouseenter={() => (focusedIndex = i)}
		>
			{item.label}
		</button>
	{/each}
</div>

<style>
	.file-context-menu {
		position: fixed;
		z-index: var(--z-dropdown, 100);
		background: var(--color-surface-elevated);
		border: 1px solid var(--color-border-subtle);
		border-radius: var(--radius-md);
		box-shadow: var(--shadow-lg);
		padding: var(--space-1) 0;
		min-width: 160px;
		outline: none;
	}

	.menu-item {
		display: flex;
		align-items: center;
		width: 100%;
		padding: var(--space-1_5) var(--space-3);
		border: none;
		background: none;
		color: var(--color-text-primary);
		font-size: var(--font-size-sm);
		font-family: inherit;
		text-align: left;
		cursor: pointer;
		transition: background-color 0.1s ease;
	}

	.menu-item:hover,
	.menu-item.focused {
		background: var(--color-state-hover-bg);
	}

	.menu-item:focus-visible {
		outline: 2px solid var(--color-accent-base);
		outline-offset: -2px;
	}

	@media (prefers-reduced-motion: reduce) {
		.menu-item {
			transition: none;
		}
	}
</style>
