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
	interface TabDef {
		id: string;
		label: string;
		disabled?: boolean;
	}

	let {
		tabs,
		activeTab,
		onchange
	}: {
		tabs: TabDef[];
		activeTab: string;
		onchange: (tabId: string) => void;
	} = $props();

	let viewport = $state(0);
	function reveal(id: string) {
		const element = document.getElementById('tab-' + id);
		const strip = element?.parentElement;
		if (!element || !strip) return;
		const bounds = strip.getBoundingClientRect(),
			tab = element.getBoundingClientRect();
		if (tab.left < bounds.left) strip.scrollLeft += tab.left - bounds.left;
		else if (tab.right > bounds.right) strip.scrollLeft += tab.right - bounds.right;
	}

	$effect(() => {
		const id = activeTab;
		if (!viewport) return;
		const frame = requestAnimationFrame(() => reveal(id));
		return () => cancelAnimationFrame(frame);
	});
	function handleKeydown(e: KeyboardEvent) {
		const enabledTabs = tabs.filter((t) => !t.disabled);
		const currentIndex = enabledTabs.findIndex((t) => t.id === activeTab);
		if (currentIndex < 0) return;

		let nextIndex = -1;
		if (e.key === 'ArrowRight') {
			e.preventDefault();
			nextIndex = (currentIndex + 1) % enabledTabs.length;
		} else if (e.key === 'ArrowLeft') {
			e.preventDefault();
			nextIndex = currentIndex === 0 ? enabledTabs.length - 1 : currentIndex - 1;
		} else if (e.key === 'Home') {
			e.preventDefault();
			nextIndex = 0;
		} else if (e.key === 'End') {
			e.preventDefault();
			nextIndex = enabledTabs.length - 1;
		}

		if (nextIndex >= 0) {
			onchange(enabledTabs[nextIndex].id);
			const el = document.getElementById(`tab-${enabledTabs[nextIndex].id}`);
			el?.focus({ preventScroll: true });
			reveal(enabledTabs[nextIndex].id);
		}
	}
</script>

<svelte:window bind:innerWidth={viewport} />

<div
	class="settings-tabs"
	role="tablist"
	aria-label="Settings"
	tabindex="-1"
	onkeydown={handleKeydown}
>
	{#each tabs as tab (tab.id)}
		<button
			id="tab-{tab.id}"
			type="button"
			role="tab"
			class="tab-button"
			class:active={tab.id === activeTab}
			aria-selected={tab.id === activeTab}
			aria-controls="tabpanel-{tab.id}"
			aria-disabled={tab.disabled ? 'true' : undefined}
			disabled={tab.disabled}
			tabindex={tab.id === activeTab ? 0 : -1}
			onclick={() => !tab.disabled && onchange(tab.id)}
		>
			{tab.label}
		</button>
	{/each}
</div>

<style>
	.settings-tabs {
		display: flex;
		overflow-x: auto;
		overflow-y: hidden;
		scrollbar-width: thin;
		gap: var(--space-1);
		border-bottom: 1px solid var(--color-border-subtle);
		margin-bottom: var(--space-4);
		position: sticky;
		top: 0;
		z-index: 3;
		background: var(--color-bg);
	}

	.tab-button {
		flex-shrink: 0;
		white-space: nowrap;
		padding: var(--space-2) var(--space-3);
		min-height: var(--space-11);
		border: none;
		background: none;
		font-family: var(--font-sans);
		font-size: var(--font-size-sm);
		font-weight: var(--font-weight-medium);
		color: var(--color-text-secondary);
		cursor: pointer;
		position: relative;
		border-bottom: 2px solid transparent;
		transition:
			color var(--duration-fast) var(--ease-out),
			border-color var(--duration-fast) var(--ease-out);
	}

	.tab-button:hover:not(:disabled) {
		color: var(--color-text-primary);
	}

	.tab-button.active {
		color: var(--color-accent-emphasis);
		border-bottom-color: var(--color-accent-emphasis);
	}

	.tab-button:disabled {
		color: var(--color-text-disabled);
		cursor: not-allowed;
	}

	.tab-button:focus-visible {
		outline: 2px solid var(--color-border-focus);
		outline-offset: -2px;
	}

	@media (prefers-reduced-motion: reduce) {
		.tab-button {
			transition: none;
		}
	}
</style>
