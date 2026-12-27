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
	import ConfirmDialog from './ConfirmDialog.svelte';
	import { chatStore } from '#lib/chat/store.svelte.ts';
	import { onDestroy } from 'svelte';
	import { fade, fly } from 'svelte/transition';
	import { modelStore } from '#lib/model/store.svelte.ts';
	import { SvelteSet } from 'svelte/reactivity';
	import type { UserFacingCapability, GroupingMode, ModelInfo } from '#lib/model/types.ts';
	import {
		filterModels,
		sortModels,
		sortModelsAlphabetical,
		filterByCapabilities,
		groupModelsByCapability,
		CAPABILITY_FILTER_LIST
	} from '#lib/model/types.ts';
	import { breakpointStore } from '#lib/stores/breakpoint.svelte.ts';
	import { reducedMotionStore } from '#lib/stores/reducedMotion.svelte.ts';
	import Spinner from './Spinner.svelte';
	import ModelPickerItem from './ModelPickerItem.svelte';
	import ModelDetailView from './ModelDetailView.svelte';
	import CapabilityBadge from './CapabilityBadge.svelte';

	let open = $state(false);
	let showAdvanced = $state(false);
	let search = $state('');
	let focusedIndex = $state(-2);
	let searchInput: HTMLInputElement | undefined = $state(undefined);
	let triggerRef: HTMLButtonElement | undefined = $state(undefined);
	let dropdownRef: HTMLDivElement | undefined = $state(undefined);
	let activeFilters: Set<UserFacingCapability> = new SvelteSet();
	let detailModelId: string | null = $state(null);

	const isMobile = $derived(breakpointStore.isCompact);
	const groupingMode = $derived(showAdvanced ? modelStore.groupingMode : 'flat');
	const pinnedIds = $derived(modelStore.pinnedModelIds);

	const favoriteModels: ModelInfo[] = $derived.by(() => {
		if (pinnedIds.size === 0 || search.trim() || activeFilters.size > 0 || groupingMode !== 'flat')
			return [];
		return modelStore.models.filter((m) => pinnedIds.has(m.id));
	});

	const mainModels: ModelInfo[] = $derived.by(() => {
		const searched = filterModels(modelStore.models, search);
		const capFiltered = filterByCapabilities(searched, activeFilters);
		return favoriteModels.length ? capFiltered.filter((m) => !pinnedIds.has(m.id)) : capFiltered;
	});

	const sortedMainModels: ModelInfo[] = $derived.by(() => {
		if (groupingMode === 'alphabetical') return sortModelsAlphabetical(mainModels);
		return sortModels(mainModels, pinnedIds);
	});

	const groupedModels = $derived.by(() => {
		if (groupingMode !== 'capability') return null;
		return groupModelsByCapability(mainModels);
	});

	const displayList: ModelInfo[] = $derived.by(() => {
		if (groupingMode === 'capability' && groupedModels) {
			return groupedModels.flatMap((g) => g.models);
		}
		return sortedMainModels;
	});

	const flatList: ModelInfo[] = $derived([...favoriteModels, ...displayList]);

	const detailModel: ModelInfo | null = $derived.by(() => {
		if (!detailModelId) return null;
		return modelStore.models.find((m) => m.id === detailModelId) ?? null;
	});

	const hasActiveFilters = $derived(activeFilters.size > 0 || search.length > 0);

	const reducedMotion = $derived(reducedMotionStore.active);

	function toggle() {
		if (modelStore.canGenerate === false) return;
		if (open) {
			close();
		} else {
			open = true;
			search = '';
			showAdvanced = false;
			focusedIndex = NO_FOCUS;
			activeFilters.clear();
			detailModelId = null;
			requestAnimationFrame(() => searchInput?.focus());
		}
	}

	function close() {
		open = false;
		search = '';
		showAdvanced = false;
		focusedIndex = NO_FOCUS;
		activeFilters.clear();
		detailModelId = null;
		triggerRef?.focus();
	}

	let pending = $state<{ id: string; thread: string; warning: string } | null>(null);
	function selectModel(id: string) {
		const target = modelStore.models.find((m) => m.id === id);
		if (target && chatStore.activeThreadId && modelStore.selectedModelId !== id) {
			const warning = chatStore.warningForModel(target);
			if (warning) {
				pending = { id, thread: chatStore.activeThreadId, warning };
				close();
				return;
			}
		}
		modelStore.selectModel(id);
		close();
	}

	function handleSelectAuto() {
		modelStore.enableAutoMode();
		close();
	}

	function handleSetDefault(id: string) {
		modelStore.setPersonalDefault(id);
		modelStore.setAutoRouting(false);
	}

	function toggleFilter(cap: UserFacingCapability) {
		if (activeFilters.has(cap)) {
			activeFilters.delete(cap);
		} else {
			activeFilters.add(cap);
		}
	}

	function clearAllFilters() {
		activeFilters.clear();
		search = '';
	}

	function handleTogglePin(id: string) {
		modelStore.togglePin(id);
	}

	function handleShowDetail(id: string) {
		detailModelId = id;
	}

	function handleDetailBack() {
		detailModelId = null;
		requestAnimationFrame(() => searchInput?.focus());
	}

	function handleDetailSelect(id: string) {
		selectModel(id);
	}

	function setGrouping(mode: GroupingMode) {
		modelStore.setGroupingMode(mode);
	}

	$effect(() => {
		void search;
		void activeFilters.size;
		void groupingMode;
		if (open) {
			focusedIndex = NO_FOCUS;
		}
	});

	$effect(() => {
		if (focusedIndex === AUTO_FOCUS) {
			const el = document.getElementById('model-option-auto');
			el?.scrollIntoView?.({ block: 'nearest' });
		} else if (focusedIndex >= 0 && flatList.length > 0) {
			const model = flatList[focusedIndex];
			if (model) {
				const el = document.getElementById(`model-option-${model.id}`);
				el?.scrollIntoView?.({ block: 'nearest' });
			}
		}
	});

	const AUTO_FOCUS = -1;
	const NO_FOCUS = -2;

	function handleKeydown(e: KeyboardEvent) {
		if (!open || detailModelId) return;
		// Enter belongs to focused controls (filters, favorites, details), not the listbox.
		if (
			e.key === 'Enter' &&
			e.target instanceof HTMLElement &&
			e.target.closest('button:not([role="option"])')
		)
			return;

		switch (e.key) {
			case 'Escape':
				e.preventDefault();
				close();
				break;
			case 'ArrowDown': {
				e.preventDefault();
				if (focusedIndex === NO_FOCUS) {
					focusedIndex = AUTO_FOCUS;
				} else if (focusedIndex === AUTO_FOCUS) {
					focusedIndex = flatList.length > 0 ? 0 : AUTO_FOCUS;
				} else {
					focusedIndex = focusedIndex + 1 < flatList.length ? focusedIndex + 1 : AUTO_FOCUS;
				}
				break;
			}
			case 'ArrowUp': {
				e.preventDefault();
				if (focusedIndex === NO_FOCUS || focusedIndex === AUTO_FOCUS) {
					focusedIndex = flatList.length > 0 ? flatList.length - 1 : AUTO_FOCUS;
				} else if (focusedIndex === 0) {
					focusedIndex = AUTO_FOCUS;
				} else {
					focusedIndex = focusedIndex - 1;
				}
				break;
			}
			case 'Home':
				e.preventDefault();
				focusedIndex = AUTO_FOCUS;
				break;
			case 'End':
				e.preventDefault();
				focusedIndex = flatList.length > 0 ? flatList.length - 1 : AUTO_FOCUS;
				break;
			case 'Enter':
				e.preventDefault();
				if (focusedIndex === AUTO_FOCUS) {
					handleSelectAuto();
				} else if (focusedIndex >= 0 && focusedIndex < flatList.length) {
					selectModel(flatList[focusedIndex].id);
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

	const isAutoMode = $derived(modelStore.isAutoMode);
	const activeModelId = $derived.by(() => {
		if (isAutoMode) return null;
		return (
			modelStore.selectedModelId ??
			modelStore.personalDefaultModel?.id ??
			modelStore.defaultModel?.id ??
			null
		);
	});
	const focusedOptionId = $derived.by(() => {
		if (focusedIndex === AUTO_FOCUS) return 'model-option-auto';
		if (focusedIndex >= 0 && focusedIndex < flatList.length) {
			return `model-option-${flatList[focusedIndex].id}`;
		}
		return undefined;
	});
</script>

<svelte:window onkeydown={handleKeydown} />

<ConfirmDialog
	open={!!pending && pending.thread === chatStore.activeThreadId}
	title="Switch model?"
	message={pending?.warning ?? ''}
	confirmLabel="Switch model"
	variant="primary"
	oncancel={() => (pending = null)}
	onconfirm={() => {
		if (pending?.thread === chatStore.activeThreadId && pending) modelStore.selectModel(pending.id);
		pending = null;
	}}
/>
<div class="model-picker">
	<button
		type="button"
		class="picker-trigger"
		bind:this={triggerRef}
		onclick={toggle}
		aria-haspopup="dialog"
		aria-expanded={open}
		aria-label="Select model"
		disabled={modelStore.canGenerate === false}
	>
		<span class="trigger-label"
			>{modelStore.canGenerate === false
				? modelStore.readiness === 'loading'
					? 'Loading models…'
					: modelStore.readiness === 'error'
						? 'Models unavailable'
						: 'No available model'
				: modelStore.displayLabel}</span
		>
		{#if isAutoMode && modelStore.autoResolvedModelId}
			<span class="auto-badge">Auto</span>
		{/if}
		<svg
			class="trigger-chevron"
			class:open
			width="12"
			height="12"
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
				{#if detailModel}
					<ModelDetailView
						model={detailModel}
						onback={handleDetailBack}
						onselect={handleDetailSelect}
						onsetdefault={handleSetDefault}
						isPersonalDefault={detailModel.id === modelStore.personalDefaultModelId}
					/>
				{:else}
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
							role="combobox"
							aria-autocomplete="list"
							aria-expanded={open}
							aria-controls="model-picker-options"
							aria-activedescendant={focusedOptionId}
						/>
					</div>
					<button
						type="button"
						class="advanced-toggle"
						aria-expanded={showAdvanced}
						onclick={() => (showAdvanced = !showAdvanced)}
					>
						<span>Filters &amp; sorting</span>
						<svg
							width="14"
							height="14"
							viewBox="0 0 24 24"
							fill="none"
							stroke="currentColor"
							stroke-width="2"
							aria-hidden="true"><polyline points="6 9 12 15 18 9" /></svg
						>
					</button>
					{#if showAdvanced}
						<div class="filter-row">
							<div class="filter-buttons" role="group" aria-label="Capability filters">
								{#each CAPABILITY_FILTER_LIST as cap (cap)}
									<button
										type="button"
										class="filter-btn"
										class:active={activeFilters.has(cap)}
										aria-pressed={activeFilters.has(cap)}
										onclick={() => toggleFilter(cap)}
									>
										<CapabilityBadge capability={cap} compact />
									</button>
								{/each}
							</div>
							{#if hasActiveFilters}
								<button type="button" class="clear-filters-btn" onclick={clearAllFilters}>
									Clear all
								</button>
							{/if}
						</div>
						<div class="grouping-row">
							<button
								type="button"
								class="grouping-btn"
								class:active={groupingMode === 'flat'}
								onclick={() => setGrouping('flat')}>All</button
							>
							<button
								type="button"
								class="grouping-btn"
								class:active={groupingMode === 'alphabetical'}
								onclick={() => setGrouping('alphabetical')}>A–Z</button
							>
							<button
								type="button"
								class="grouping-btn"
								class:active={groupingMode === 'capability'}
								onclick={() => setGrouping('capability')}>By Capability</button
							>
						</div>
					{/if}
					<div
						class="picker-list"
						id="model-picker-options"
						role="listbox"
						tabindex="-1"
						aria-label="Available models"
						aria-activedescendant={focusedOptionId}
					>
						{#if modelStore.loadError}
							<button type="button" class="picker-item" onclick={() => modelStore.loadModels()}
								>Unable to update models. Retry</button
							>
						{/if}
						{#if modelStore.isLoading && !modelStore.models.length}
							<div class="picker-loading">
								<Spinner size="md" />
							</div>
						{:else}
							<button
								type="button"
								class="picker-item auto-entry"
								class:active={isAutoMode}
								class:focused={focusedIndex === AUTO_FOCUS}
								id="model-option-auto"
								role="option"
								aria-selected={isAutoMode}
								onclick={handleSelectAuto}
							>
								<div class="item-header">
									<svg
										class="auto-icon"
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
											d="M12 3l1.912 5.813a2 2 0 001.272 1.272L21 12l-5.816 1.915a2 2 0 00-1.272 1.272L12 21l-1.912-5.813a2 2 0 00-1.272-1.272L3 12l5.816-1.915a2 2 0 001.272-1.272L12 3z"
										/>
									</svg>
									<span class="item-name">Use auto</span>
								</div>
								<div class="item-meta">
									<p class="item-desc">Let the system choose the best model for each request</p>
								</div>
							</button>
							<div class="section-divider"></div>
							{#if favoriteModels.length > 0}
								<div class="section-header">Favorites</div>
								{#each favoriteModels as model (model.id)}
									<ModelPickerItem
										{model}
										active={model.id === activeModelId}
										focused={flatList.indexOf(model) === focusedIndex}
										userPinned={pinnedIds.has(model.id)}
										highlightQuery={search}
										onselect={() => selectModel(model.id)}
										ontogglepin={handleTogglePin}
										ondetail={handleShowDetail}
										onsetdefault={handleSetDefault}
										isPersonalDefault={model.id === modelStore.personalDefaultModelId}
									/>
								{/each}
								<div class="section-divider"></div>
							{/if}
							{#if groupingMode === 'capability' && groupedModels}
								{#each groupedModels as group (group.label)}
									{#if group.models.length > 0}
										<div class="section-header">{group.label}</div>
										{#each group.models as model (model.id)}
											<ModelPickerItem
												{model}
												active={model.id === activeModelId}
												focused={flatList.indexOf(model) === focusedIndex}
												userPinned={pinnedIds.has(model.id)}
												highlightQuery={search}
												onselect={() => selectModel(model.id)}
												ontogglepin={handleTogglePin}
												ondetail={handleShowDetail}
												onsetdefault={handleSetDefault}
												isPersonalDefault={model.id === modelStore.personalDefaultModelId}
											/>
										{/each}
									{/if}
								{/each}
							{:else if flatList.length === 0}
								<div class="picker-empty" role="status" aria-live="polite">
									No models match your search
								</div>
							{:else}
								{#each displayList as model (model.id)}
									<ModelPickerItem
										{model}
										active={model.id === activeModelId}
										focused={flatList.indexOf(model) === focusedIndex}
										userPinned={pinnedIds.has(model.id)}
										highlightQuery={search}
										onselect={() => selectModel(model.id)}
										ontogglepin={handleTogglePin}
										ondetail={handleShowDetail}
										onsetdefault={handleSetDefault}
										isPersonalDefault={model.id === modelStore.personalDefaultModelId}
									/>
								{/each}
							{/if}
						{/if}
					</div>
				{/if}
			</div>
		{:else}
			<div
				class="picker-dropdown"
				role="dialog"
				aria-label="Model picker"
				aria-modal="false"
				tabindex="-1"
				bind:this={dropdownRef}
				onkeydown={handleSheetKeydown}
			>
				{#if detailModel}
					<ModelDetailView
						model={detailModel}
						onback={handleDetailBack}
						onselect={handleDetailSelect}
						onsetdefault={handleSetDefault}
						isPersonalDefault={detailModel.id === modelStore.personalDefaultModelId}
					/>
				{:else}
					<div class="picker-search">
						<input
							bind:this={searchInput}
							bind:value={search}
							type="text"
							placeholder="Search models..."
							aria-label="Search models"
							role="combobox"
							aria-autocomplete="list"
							aria-expanded={open}
							aria-controls="model-picker-options"
							aria-activedescendant={focusedOptionId}
						/>
					</div>
					<button
						type="button"
						class="advanced-toggle"
						aria-expanded={showAdvanced}
						onclick={() => (showAdvanced = !showAdvanced)}
					>
						<span>Filters &amp; sorting</span>
						<svg
							width="14"
							height="14"
							viewBox="0 0 24 24"
							fill="none"
							stroke="currentColor"
							stroke-width="2"
							aria-hidden="true"><polyline points="6 9 12 15 18 9" /></svg
						>
					</button>
					{#if showAdvanced}
						<div class="filter-row">
							<div class="filter-buttons" role="group" aria-label="Capability filters">
								{#each CAPABILITY_FILTER_LIST as cap (cap)}
									<button
										type="button"
										class="filter-btn"
										class:active={activeFilters.has(cap)}
										aria-pressed={activeFilters.has(cap)}
										onclick={() => toggleFilter(cap)}
									>
										<CapabilityBadge capability={cap} compact />
									</button>
								{/each}
							</div>
							{#if hasActiveFilters}
								<button type="button" class="clear-filters-btn" onclick={clearAllFilters}>
									Clear all
								</button>
							{/if}
						</div>
						<div class="grouping-row">
							<button
								type="button"
								class="grouping-btn"
								class:active={groupingMode === 'flat'}
								onclick={() => setGrouping('flat')}>All</button
							>
							<button
								type="button"
								class="grouping-btn"
								class:active={groupingMode === 'alphabetical'}
								onclick={() => setGrouping('alphabetical')}>A–Z</button
							>
							<button
								type="button"
								class="grouping-btn"
								class:active={groupingMode === 'capability'}
								onclick={() => setGrouping('capability')}>By Capability</button
							>
						</div>
					{/if}
					<div
						class="picker-list"
						id="model-picker-options"
						role="listbox"
						tabindex="-1"
						aria-label="Available models"
						aria-activedescendant={focusedOptionId}
					>
						{#if modelStore.loadError}
							<button type="button" class="picker-item" onclick={() => modelStore.loadModels()}
								>Unable to update models. Retry</button
							>
						{/if}
						{#if modelStore.isLoading && !modelStore.models.length}
							<div class="picker-loading">
								<Spinner size="md" />
							</div>
						{:else}
							<button
								type="button"
								class="picker-item auto-entry"
								class:active={isAutoMode}
								class:focused={focusedIndex === AUTO_FOCUS}
								id="model-option-auto"
								role="option"
								aria-selected={isAutoMode}
								onclick={handleSelectAuto}
							>
								<div class="item-header">
									<svg
										class="auto-icon"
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
											d="M12 3l1.912 5.813a2 2 0 001.272 1.272L21 12l-5.816 1.915a2 2 0 00-1.272 1.272L12 21l-1.912-5.813a2 2 0 00-1.272-1.272L3 12l5.816-1.915a2 2 0 001.272-1.272L12 3z"
										/>
									</svg>
									<span class="item-name">Use auto</span>
								</div>
								<div class="item-meta">
									<p class="item-desc">Let the system choose the best model for each request</p>
								</div>
							</button>
							<div class="section-divider"></div>
							{#if favoriteModels.length > 0}
								<div class="section-header">Favorites</div>
								{#each favoriteModels as model (model.id)}
									<ModelPickerItem
										{model}
										active={model.id === activeModelId}
										focused={flatList.indexOf(model) === focusedIndex}
										userPinned={pinnedIds.has(model.id)}
										highlightQuery={search}
										onselect={() => selectModel(model.id)}
										ontogglepin={handleTogglePin}
										ondetail={handleShowDetail}
										onsetdefault={handleSetDefault}
										isPersonalDefault={model.id === modelStore.personalDefaultModelId}
									/>
								{/each}
								<div class="section-divider"></div>
							{/if}
							{#if groupingMode === 'capability' && groupedModels}
								{#each groupedModels as group (group.label)}
									{#if group.models.length > 0}
										<div class="section-header">{group.label}</div>
										{#each group.models as model (model.id)}
											<ModelPickerItem
												{model}
												active={model.id === activeModelId}
												focused={flatList.indexOf(model) === focusedIndex}
												userPinned={pinnedIds.has(model.id)}
												highlightQuery={search}
												onselect={() => selectModel(model.id)}
												ontogglepin={handleTogglePin}
												ondetail={handleShowDetail}
												onsetdefault={handleSetDefault}
												isPersonalDefault={model.id === modelStore.personalDefaultModelId}
											/>
										{/each}
									{/if}
								{/each}
							{:else if flatList.length === 0}
								<div class="picker-empty" role="status" aria-live="polite">
									No models match your search
								</div>
							{:else}
								{#each displayList as model (model.id)}
									<ModelPickerItem
										{model}
										active={model.id === activeModelId}
										focused={flatList.indexOf(model) === focusedIndex}
										userPinned={pinnedIds.has(model.id)}
										highlightQuery={search}
										onselect={() => selectModel(model.id)}
										ontogglepin={handleTogglePin}
										ondetail={handleShowDetail}
										onsetdefault={handleSetDefault}
										isPersonalDefault={model.id === modelStore.personalDefaultModelId}
									/>
								{/each}
							{/if}
						{/if}
					</div>
				{/if}
			</div>
		{/if}
	{/if}
</div>

<style>
	.model-picker {
		min-width: 0;
		max-width: 100%;
		position: relative;
	}

	.picker-trigger {
		display: flex;
		align-items: center;
		gap: var(--space-1);
		padding: var(--space-1) var(--space-2);
		border: none;
		border-radius: var(--radius-md);
		background: transparent;
		color: var(--color-text-primary);
		font-family: var(--font-sans);
		font-size: var(--font-size-sm);
		font-weight: var(--font-weight-medium);
		cursor: pointer;
		min-height: var(--space-10);
		max-width: min(220px, 100%);
		transition: background-color var(--duration-fast) var(--ease-out);
	}

	.picker-trigger:hover {
		background: var(--color-state-hover-bg);
	}

	.picker-trigger:focus-visible {
		outline: 2px solid var(--color-border-focus);
		outline-offset: -2px;
	}

	.trigger-label {
		flex: 1;
		min-width: 0;
		overflow: hidden;
		text-overflow: ellipsis;
		white-space: nowrap;
	}

	.auto-badge {
		flex-shrink: 0;
		font-size: var(--font-size-xs);
		font-weight: var(--font-weight-semibold);
		color: var(--color-accent-emphasis);
		padding: 0 var(--space-1);
		background: var(--color-accent-subtle-bg);
		border-radius: var(--radius-full);
		letter-spacing: var(--tracking-wide);
		text-transform: uppercase;
		line-height: 1.5;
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
		width: min(21rem, calc(100vw - 1rem));
		max-height: min(32rem, 70dvh);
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

	.advanced-toggle {
		width: calc(100% - var(--space-6));
		margin: 0 var(--space-3) var(--space-1);
		padding: var(--space-2) var(--space-3);
		border: 0;
		border-radius: var(--radius-md);
		background: transparent;
		color: var(--color-text-secondary);
		font-size: var(--font-size-xs);
		font-weight: var(--font-weight-medium);
		text-align: left;
		cursor: pointer;
		display: flex;
		align-items: center;
		justify-content: space-between;
	}

	.advanced-toggle:hover {
		background: var(--color-state-hover-bg);
		color: var(--color-text-primary);
	}
	.advanced-toggle:focus-visible {
		outline: 2px solid var(--color-border-focus);
		outline-offset: -2px;
	}
	.advanced-toggle[aria-expanded='true'] svg {
		transform: rotate(180deg);
	}

	.filter-row {
		display: flex;
		align-items: center;
		gap: var(--space-2);
		padding: 0 var(--space-3) var(--space-2);
		flex-shrink: 0;
	}

	.filter-buttons {
		display: flex;
		flex-wrap: wrap;
		gap: var(--space-1);
		flex: 1;
		min-width: 0;
	}

	.filter-btn {
		display: inline-flex;
		align-items: center;
		padding: var(--space-1) var(--space-1_5);
		border: 1px solid var(--color-border-subtle);
		border-radius: var(--radius-md);
		background: transparent;
		cursor: pointer;
		transition:
			background-color var(--duration-fast) var(--ease-out),
			border-color var(--duration-fast) var(--ease-out);
	}

	.filter-btn:hover {
		background: var(--color-state-hover-bg);
	}

	.filter-btn.active {
		background: var(--color-accent-subtle-bg);
		border-color: var(--color-accent-base);
	}

	.filter-btn:focus-visible {
		outline: 2px solid var(--color-border-focus);
		outline-offset: -2px;
	}

	.clear-filters-btn {
		flex-shrink: 0;
		padding: 0;
		border: none;
		background: none;
		font-family: var(--font-sans);
		font-size: var(--font-size-xs);
		color: var(--color-accent);
		cursor: pointer;
		white-space: nowrap;
	}

	.clear-filters-btn:hover {
		text-decoration: underline;
	}

	.clear-filters-btn:focus-visible {
		outline: 2px solid var(--color-border-focus);
		outline-offset: 2px;
	}

	.grouping-row {
		display: flex;
		gap: var(--space-0_5);
		padding: 0 var(--space-3) var(--space-2);
		flex-shrink: 0;
	}

	.grouping-btn {
		flex: 1;
		padding: var(--space-1) var(--space-2);
		border: 1px solid var(--color-border-subtle);
		border-radius: var(--radius-md);
		background: transparent;
		font-family: var(--font-sans);
		font-size: var(--font-size-xs);
		color: var(--color-text-secondary);
		cursor: pointer;
		text-align: center;
		transition:
			background-color var(--duration-fast) var(--ease-out),
			border-color var(--duration-fast) var(--ease-out),
			color var(--duration-fast) var(--ease-out);
	}

	.grouping-btn:hover {
		background: var(--color-state-hover-bg);
	}

	.grouping-btn.active {
		background: var(--color-accent-subtle-bg);
		border-color: var(--color-accent-base);
		color: var(--color-accent);
		font-weight: var(--font-weight-medium);
	}

	.grouping-btn:focus-visible {
		outline: 2px solid var(--color-border-focus);
		outline-offset: -2px;
	}

	.section-header {
		padding: var(--space-2) var(--space-3) var(--space-1);
		font-size: var(--font-size-xs);
		font-weight: var(--font-weight-medium);
		color: var(--color-text-tertiary);
		text-transform: uppercase;
		letter-spacing: var(--tracking-wide);
		user-select: none;
	}

	.section-divider {
		height: 1px;
		background: var(--color-border-subtle);
		margin: var(--space-1) var(--space-3);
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

	.auto-entry {
		display: flex;
		flex-direction: column;
		gap: var(--space-1);
		width: 100%;
		padding: var(--space-2_5) var(--space-3);
		min-height: var(--space-11);
		border: none;
		border-radius: var(--radius-md);
		background: transparent;
		color: var(--color-text-primary);
		font-family: var(--font-sans);
		font-size: var(--font-size-sm);
		text-align: left;
		cursor: pointer;
		transition: background-color var(--duration-fast) var(--ease-out);
	}

	.auto-entry:hover,
	.auto-entry.focused {
		background: var(--color-state-hover-bg);
	}

	.auto-entry.active {
		background: var(--color-accent-subtle-bg);
		color: var(--color-accent);
	}

	.auto-entry:focus-visible {
		outline: 2px solid var(--color-border-focus);
		outline-offset: -2px;
	}

	.auto-entry .item-header {
		display: flex;
		align-items: center;
		gap: var(--space-2);
	}

	.auto-entry .item-name {
		font-weight: var(--font-weight-medium);
	}

	.auto-entry .item-meta {
		display: flex;
		flex-direction: column;
	}

	.auto-entry .item-desc {
		margin: 0;
		font-size: var(--font-size-xs);
		color: var(--color-text-tertiary);
	}

	.auto-entry.active .item-desc {
		color: var(--color-accent);
		opacity: 0.7;
	}

	.auto-icon {
		flex-shrink: 0;
		color: var(--color-accent);
	}

	@media (prefers-reduced-motion: reduce) {
		.trigger-chevron {
			transition: none;
		}

		.picker-trigger,
		.sheet-close,
		.filter-btn,
		.grouping-btn {
			transition: none;
		}
	}
</style>
