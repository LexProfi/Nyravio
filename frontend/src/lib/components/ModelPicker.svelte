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
	import { onDestroy } from 'svelte';
	import { fade, fly } from 'svelte/transition';
	import { modelStore } from '#lib/model/store.svelte.ts';
	import { filterModels, sortModels } from '#lib/model/types.ts';
	import { breakpointStore } from '#lib/stores/breakpoint.svelte.ts';
	import { reducedMotionStore } from '#lib/stores/reducedMotion.svelte.ts';
	import Spinner from './Spinner.svelte';
	import ModelPickerItem from './ModelPickerItem.svelte';

	let open = $state(false);
	let search = $state('');
	let focusedIndex = $state(-1);
	let searchInput: HTMLInputElement | undefined = $state(undefined);
	let triggerRef: HTMLButtonElement | undefined = $state(undefined);
	let dropdownRef: HTMLDivElement | undefined = $state(undefined);

	const isMobile = $derived(breakpointStore.isCompact);
	const sorted = $derived(sortModels(modelStore.models));
	const filtered = $derived(filterModels(sorted, search));

	const reducedMotion = $derived(reducedMotionStore.active);

	function toggle() {
		if (open) {
			close();
		} else {
			open = true;
			search = '';
			focusedIndex = -1;
			requestAnimationFrame(() => searchInput?.focus());
		}
	}

	function close() {
		open = false;
		search = '';
		focusedIndex = -1;
		triggerRef?.focus();
	}

	function selectModel(id: string) {
		modelStore.selectModel(id);
		close();
	}

	$effect(() => {
		void search;
		if (open) {
			focusedIndex = -1;
		}
	});

	$effect(() => {
		if (focusedIndex >= 0 && filtered.length > 0) {
			const el = document.getElementById(`model-option-${filtered[focusedIndex].id}`);
			el?.scrollIntoView?.({ block: 'nearest' });
		}
	});

	function handleKeydown(e: KeyboardEvent) {
		if (!open) return;

		switch (e.key) {
			case 'Escape':
				e.preventDefault();
				close();
				break;
			case 'ArrowDown':
				e.preventDefault();
				if (filtered.length === 0) return;
				focusedIndex = (focusedIndex + 1) % filtered.length;
				break;
			case 'ArrowUp':
				e.preventDefault();
				if (filtered.length === 0) return;
				focusedIndex = focusedIndex <= 0 ? filtered.length - 1 : focusedIndex - 1;
				break;
			case 'Home':
				e.preventDefault();
				if (filtered.length > 0) focusedIndex = 0;
				break;
			case 'End':
				e.preventDefault();
				if (filtered.length > 0) focusedIndex = filtered.length - 1;
				break;
			case 'Enter':
				e.preventDefault();
				if (focusedIndex >= 0 && focusedIndex < filtered.length) {
					selectModel(filtered[focusedIndex].id);
				}
				break;
		}
	}

	function handleSheetKeydown(e: KeyboardEvent) {
		if (e.key !== 'Tab') return;
		const sheet = e.currentTarget as HTMLElement;
		const focusable = sheet.querySelectorAll<HTMLElement>(
			'button, [href], input, select, textarea, [tabindex]:not([tabindex="-1"])'
		);
		if (focusable.length === 0) return;
		const first = focusable[0];
		const last = focusable[focusable.length - 1];
		if (e.shiftKey) {
			if (document.activeElement === first) {
				e.preventDefault();
				last.focus();
			}
		} else {
			if (document.activeElement === last) {
				e.preventDefault();
				first.focus();
			}
		}
	}

	function handleClickOutside(e: MouseEvent) {
		if (!open || isMobile) return;
		const target = e.target as Node;
		if (triggerRef?.contains(target)) return;
		if (dropdownRef?.contains(target)) return;
		close();
	}

	let clickOutsideCleanup: (() => void) | null = null;

	$effect(() => {
		if (open && !isMobile) {
			document.addEventListener('mousedown', handleClickOutside);
			clickOutsideCleanup = () => document.removeEventListener('mousedown', handleClickOutside);
		} else {
			clickOutsideCleanup?.();
			clickOutsideCleanup = null;
		}
	});

	$effect(() => {
		if (open && isMobile) {
			document.body.style.overflow = 'hidden';
			return () => {
				document.body.style.overflow = '';
			};
		}
	});

	onDestroy(() => {
		clickOutsideCleanup?.();
		document.body.style.overflow = '';
	});

	const activeModelId = $derived(modelStore.selectedModelId ?? modelStore.defaultModel?.id ?? null);
	const focusedOptionId = $derived(
		focusedIndex >= 0 && focusedIndex < filtered.length
			? `model-option-${filtered[focusedIndex].id}`
			: undefined
	);
</script>

<svelte:window onkeydown={handleKeydown} />

<div class="model-picker">
	<button
		type="button"
		class="picker-trigger"
		bind:this={triggerRef}
		onclick={toggle}
		aria-haspopup="listbox"
		aria-expanded={open}
		aria-label="Select model"
	>
		<span class="trigger-label">{modelStore.displayLabel}</span>
		<svg
			class="trigger-chevron"
			class:open
			width="14"
			height="14"
			viewBox="0 0 24 24"
			fill="none"
			stroke="currentColor"
			stroke-width="2"
			aria-hidden="true"
		>
			<polyline points="6 9 12 15 18 9" />
		</svg>
	</button>

	{#if open}
		{#if isMobile}
			<div
				class="picker-backdrop"
				onclick={close}
				role="presentation"
				transition:fade={{ duration: reducedMotion ? 0 : 150 }}
			></div>
			<div
				class="picker-sheet"
				role="dialog"
				aria-label="Model picker"
				aria-modal="true"
				tabindex="-1"
				onkeydown={handleSheetKeydown}
				transition:fly={{ y: 300, duration: reducedMotion ? 0 : 200 }}
			>
				<div class="sheet-header">
					<span class="sheet-title">Select model</span>
					<button type="button" class="sheet-close" onclick={close} aria-label="Close">
						<svg
							width="20"
							height="20"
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
				<div class="picker-search">
					<input
						bind:this={searchInput}
						bind:value={search}
						type="text"
						placeholder="Search models..."
						aria-label="Search models"
					/>
				</div>
				<div
					class="picker-list"
					role="listbox"
					tabindex="-1"
					aria-label="Available models"
					aria-activedescendant={focusedOptionId}
				>
					{#if modelStore.isLoading}
						<div class="picker-loading">
							<Spinner size="md" />
						</div>
					{:else if filtered.length === 0}
						<div class="picker-empty" role="status" aria-live="polite">No models found</div>
					{:else}
						{#each filtered as model, i (model.id)}
							<ModelPickerItem
								{model}
								active={model.id === activeModelId}
								focused={i === focusedIndex}
								onselect={() => selectModel(model.id)}
							/>
						{/each}
					{/if}
				</div>
			</div>
		{:else}
			<div
				class="picker-dropdown"
				role="dialog"
				aria-label="Model picker"
				aria-modal="true"
				tabindex="-1"
				bind:this={dropdownRef}
				onkeydown={handleSheetKeydown}
			>
				<div class="picker-search">
					<input
						bind:this={searchInput}
						bind:value={search}
						type="text"
						placeholder="Search models..."
						aria-label="Search models"
					/>
				</div>
				<div
					class="picker-list"
					role="listbox"
					tabindex="-1"
					aria-label="Available models"
					aria-activedescendant={focusedOptionId}
				>
					{#if modelStore.isLoading}
						<div class="picker-loading">
							<Spinner size="md" />
						</div>
					{:else if filtered.length === 0}
						<div class="picker-empty" role="status" aria-live="polite">No models found</div>
					{:else}
						{#each filtered as model, i (model.id)}
							<ModelPickerItem
								{model}
								active={model.id === activeModelId}
								focused={i === focusedIndex}
								onselect={() => selectModel(model.id)}
							/>
						{/each}
					{/if}
				</div>
			</div>
		{/if}
	{/if}
</div>

<style>
	.model-picker {
		position: relative;
	}

	.picker-trigger {
		display: flex;
		align-items: center;
		gap: var(--space-1_5);
		padding: var(--space-1_5) var(--space-2_5);
		border: 1px solid var(--color-border-default);
		border-radius: var(--radius-md);
		background: var(--color-surface-elevated);
		color: var(--color-text-primary);
		font-family: var(--font-sans);
		font-size: var(--font-size-sm);
		cursor: pointer;
		min-height: var(--space-11);
		max-width: 220px;
		transition:
			border-color var(--duration-fast) var(--ease-out),
			background-color var(--duration-fast) var(--ease-out);
	}

	.picker-trigger:hover {
		border-color: var(--color-border-focus);
		background: var(--color-state-hover-bg);
	}

	.picker-trigger:focus-visible {
		outline: 2px solid var(--color-border-focus);
		outline-offset: 2px;
	}

	.trigger-label {
		flex: 1;
		min-width: 0;
		overflow: hidden;
		text-overflow: ellipsis;
		white-space: nowrap;
	}

	.trigger-chevron {
		flex-shrink: 0;
		color: var(--color-text-tertiary);
		transition: transform var(--duration-fast) var(--ease-out);
	}

	.trigger-chevron.open {
		transform: rotate(180deg);
	}

	.picker-dropdown {
		position: absolute;
		top: calc(100% + var(--space-1));
		left: 0;
		width: 320px;
		max-height: 400px;
		display: flex;
		flex-direction: column;
		background: var(--color-surface-elevated);
		border: 1px solid var(--color-border-subtle);
		border-radius: var(--radius-lg);
		box-shadow: var(--shadow-lg);
		z-index: var(--z-dropdown);
		overflow: hidden;
	}

	.picker-backdrop {
		position: fixed;
		inset: 0;
		background-color: var(--color-overlay);
		z-index: calc(var(--z-modal) - 1);
		backdrop-filter: blur(var(--blur-sm));
	}

	.picker-sheet {
		position: fixed;
		bottom: 0;
		left: 0;
		right: 0;
		max-height: 70vh;
		display: flex;
		flex-direction: column;
		background: var(--color-surface-elevated);
		border-top-left-radius: var(--radius-xl);
		border-top-right-radius: var(--radius-xl);
		box-shadow: var(--shadow-lg);
		z-index: var(--z-modal);
		overflow: hidden;
	}

	.sheet-header {
		display: flex;
		align-items: center;
		justify-content: space-between;
		padding: var(--space-3) var(--space-4);
		flex-shrink: 0;
	}

	.sheet-title {
		font-size: var(--font-size-base);
		font-weight: var(--font-weight-semibold);
		color: var(--color-text-primary);
	}

	.sheet-close {
		display: flex;
		align-items: center;
		justify-content: center;
		width: var(--space-11);
		height: var(--space-11);
		border-radius: var(--radius-md);
		border: none;
		background: none;
		color: var(--color-text-secondary);
		cursor: pointer;
		transition:
			background-color var(--duration-fast) var(--ease-out),
			color var(--duration-fast) var(--ease-out);
	}

	.sheet-close:hover {
		background-color: var(--color-state-hover-bg);
		color: var(--color-text-primary);
	}

	.sheet-close:focus-visible {
		outline: 2px solid var(--color-border-focus);
		outline-offset: -2px;
	}

	.picker-search {
		padding: var(--space-2) var(--space-3);
		flex-shrink: 0;
	}

	.picker-search input {
		width: 100%;
		padding: var(--space-2) var(--space-3);
		border: 1px solid var(--color-border-default);
		border-radius: var(--radius-md);
		background: var(--color-surface);
		color: var(--color-text-primary);
		font-family: var(--font-sans);
		font-size: var(--font-size-sm);
	}

	.picker-search input::placeholder {
		color: var(--color-text-disabled);
	}

	.picker-search input:focus {
		outline: none;
		border-color: var(--color-border-focus);
		box-shadow: 0 0 0 1px var(--color-border-focus);
	}

	.picker-list {
		flex: 1;
		overflow-y: auto;
		padding: var(--space-1) var(--space-2);
	}

	.picker-loading {
		display: flex;
		align-items: center;
		justify-content: center;
		padding: var(--space-6);
	}

	.picker-empty {
		text-align: center;
		padding: var(--space-6);
		color: var(--color-text-tertiary);
		font-size: var(--font-size-sm);
	}

	@media (prefers-reduced-motion: reduce) {
		.trigger-chevron {
			transition: none;
		}

		.picker-trigger,
		.sheet-close {
			transition: none;
		}
	}
</style>
