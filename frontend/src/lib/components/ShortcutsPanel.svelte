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
	import { shortcutStore } from '#lib/shortcuts/registry.svelte.ts';
	import { formatKeyCombo } from '#lib/shortcuts/platform.ts';
	import { reducedMotionStore } from '#lib/stores/reducedMotion.svelte.ts';
	import type { ShortcutContext } from '#lib/shortcuts/types.ts';

	let {
		open,
		onclose
	}: {
		open: boolean;
		onclose: () => void;
	} = $props();

	let panelRef: HTMLDivElement | undefined = $state(undefined);
	let searchQuery = $state('');
	let previouslyFocused: Element | null = $state(null);

	const transitionDuration = $derived(reducedMotionStore.active ? 0 : 150);
	const populatedContexts = $derived(shortcutStore.getPopulatedContexts());

	const filteredShortcuts = $derived.by(() => {
		const query = searchQuery.toLowerCase().trim();
		if (!query) return null;
		return shortcutStore.shortcuts.filter(
			(s) =>
				s.label.toLowerCase().includes(query) ||
				formatKeyCombo(shortcutStore.getBinding(s.id) ?? s.defaultBinding)
					.toLowerCase()
					.includes(query)
		);
	});

	const resultCount = $derived(filteredShortcuts ? filteredShortcuts.length : null);

	$effect(() => {
		if (open) {
			previouslyFocused = document.activeElement;
			searchQuery = '';
			requestAnimationFrame(() => {
				const input = panelRef?.querySelector<HTMLInputElement>('.shortcuts-search-input');
				input?.focus();
			});
		} else if (previouslyFocused) {
			(previouslyFocused as HTMLElement).focus?.();
			previouslyFocused = null;
		}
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
			if (e.key === 'Tab' && panelRef) {
				const focusable = panelRef.querySelectorAll<HTMLElement>(
					'button, [href], input, select, textarea, [tabindex]:not([tabindex="-1"])'
				);
				if (focusable.length === 0) return;
				const first = focusable[0];
				const last = focusable[focusable.length - 1];
				if (e.shiftKey && document.activeElement === first) {
					e.preventDefault();
					last.focus();
				} else if (!e.shiftKey && document.activeElement === last) {
					e.preventDefault();
					first.focus();
				}
			}
		}
		document.addEventListener('keydown', handleKeydown, true);
		return () => document.removeEventListener('keydown', handleKeydown, true);
	});

	function getContextLabel(ctx: ShortcutContext): string {
		return shortcutStore.contextLabels[ctx];
	}
</script>

{#if open}
	<div
		class="shortcuts-backdrop"
		onclick={onclose}
		role="presentation"
		transition:fade={{ duration: transitionDuration }}
	></div>
	<div
		class="shortcuts-panel"
		role="dialog"
		aria-modal="true"
		aria-labelledby="shortcuts-panel-title"
		tabindex="-1"
		bind:this={panelRef}
		transition:fly={{ y: 8, duration: transitionDuration }}
	>
		<div class="shortcuts-header">
			<h2 id="shortcuts-panel-title" class="shortcuts-title">Keyboard shortcuts</h2>
			<button
				type="button"
				class="shortcuts-close"
				onclick={onclose}
				aria-label="Close shortcuts panel"
			>
				<svg width="16" height="16" viewBox="0 0 16 16" fill="none" aria-hidden="true">
					<path
						d="M4 4l8 8M12 4l-8 8"
						stroke="currentColor"
						stroke-width="1.5"
						stroke-linecap="round"
					/>
				</svg>
			</button>
		</div>

		<div class="shortcuts-search">
			<input
				type="search"
				class="shortcuts-search-input"
				placeholder="Search shortcuts..."
				bind:value={searchQuery}
				aria-label="Filter shortcuts"
				aria-controls="shortcuts-results"
			/>
		</div>

		{#if resultCount !== null}
			<div class="sr-only" role="status" aria-live="polite" aria-atomic="true">
				{resultCount === 0
					? 'No shortcuts found'
					: `${resultCount} shortcut${resultCount === 1 ? '' : 's'} found`}
			</div>
		{/if}

		<div class="shortcuts-content" id="shortcuts-results">
			{#if filteredShortcuts}
				{#if filteredShortcuts.length === 0}
					<p class="shortcuts-empty" role="status">No shortcuts match your search.</p>
				{:else}
					<div class="shortcuts-section">
						<div class="shortcuts-list" role="list">
							{#each filteredShortcuts as shortcut (shortcut.id)}
								<div class="shortcut-row" role="listitem">
									<span class="shortcut-label">{shortcut.label}</span>
									<kbd class="shortcut-keys"
										>{formatKeyCombo(
											shortcutStore.getBinding(shortcut.id) ?? shortcut.defaultBinding
										)}</kbd
									>
								</div>
							{/each}
						</div>
					</div>
				{/if}
			{:else}
				{#each populatedContexts as ctx (ctx)}
					{@const contextShortcuts = shortcutStore.getShortcutsByContext(ctx)}
					{#if contextShortcuts.length > 0}
						<div class="shortcuts-section">
							<h3 class="section-heading">{getContextLabel(ctx)}</h3>
							<div class="shortcuts-list" role="list">
								{#each contextShortcuts as shortcut (shortcut.id)}
									<div class="shortcut-row" role="listitem">
										<span class="shortcut-label">{shortcut.label}</span>
										<kbd class="shortcut-keys"
											>{formatKeyCombo(
												shortcutStore.getBinding(shortcut.id) ?? shortcut.defaultBinding
											)}</kbd
										>
									</div>
								{/each}
							</div>
						</div>
					{/if}
				{/each}
			{/if}
		</div>
	</div>
{/if}

<style>
	.shortcuts-backdrop {
		position: fixed;
		inset: 0;
		background-color: var(--color-overlay);
		z-index: var(--z-modal);
		backdrop-filter: blur(var(--blur-sm));
	}

	.shortcuts-panel {
		position: fixed;
		top: 50%;
		left: 50%;
		transform: translate(-50%, -50%);
		width: calc(100% - var(--space-8));
		max-width: 560px;
		max-height: calc(100dvh - var(--space-16));
		background: var(--color-surface-elevated);
		border-radius: var(--radius-lg);
		box-shadow: var(--shadow-lg);
		z-index: calc(var(--z-modal) + 1);
		display: flex;
		flex-direction: column;
		overflow: hidden;
	}

	.shortcuts-header {
		display: flex;
		align-items: center;
		justify-content: space-between;
		padding: var(--space-4) var(--space-5);
		border-bottom: 1px solid var(--color-border-subtle);
	}

	.shortcuts-title {
		font-size: var(--font-size-base);
		font-weight: var(--font-weight-semibold);
		color: var(--color-text-primary);
		margin: 0;
	}

	.shortcuts-close {
		display: flex;
		align-items: center;
		justify-content: center;
		width: var(--space-10);
		height: var(--space-10);
		border: none;
		background: none;
		color: var(--color-text-tertiary);
		cursor: pointer;
		border-radius: var(--radius-md);
		transition:
			background-color var(--duration-fast) var(--ease-out),
			color var(--duration-fast) var(--ease-out);
	}

	.shortcuts-close:hover {
		color: var(--color-text-primary);
		background-color: var(--color-state-hover-bg);
	}

	.shortcuts-close:focus-visible {
		outline: 2px solid var(--color-border-focus);
		outline-offset: 2px;
	}

	.shortcuts-search {
		padding: var(--space-3) var(--space-5);
		border-bottom: 1px solid var(--color-border-subtle);
	}

	.shortcuts-search-input {
		width: 100%;
		padding: var(--space-2) var(--space-3);
		background: var(--color-surface-sunken);
		border: 1px solid var(--color-border-subtle);
		border-radius: var(--radius-md);
		font-family: var(--font-sans);
		font-size: var(--font-size-sm);
		color: var(--color-text-primary);
		outline: none;
		transition: border-color var(--duration-fast) var(--ease-out);
	}

	.shortcuts-search-input::placeholder {
		color: var(--color-text-tertiary);
	}

	.shortcuts-search-input:focus {
		border-color: var(--color-border-focus);
	}

	.shortcuts-content {
		padding: var(--space-3) var(--space-5) var(--space-5);
		overflow-y: auto;
		flex: 1;
	}

	.shortcuts-section {
		margin-bottom: var(--space-4);
	}

	.shortcuts-section:last-child {
		margin-bottom: 0;
	}

	.section-heading {
		font-size: var(--font-size-xs);
		font-weight: var(--font-weight-semibold);
		color: var(--color-text-tertiary);
		text-transform: uppercase;
		letter-spacing: var(--tracking-wide);
		margin: 0 0 var(--space-2) 0;
		padding-top: var(--space-2);
	}

	.shortcuts-list {
		display: flex;
		flex-direction: column;
		gap: 0;
	}

	.shortcut-row {
		display: flex;
		align-items: center;
		justify-content: space-between;
		padding: var(--space-1_5) var(--space-2);
		border-radius: var(--radius-sm);
	}

	.shortcut-row:hover {
		background: var(--color-state-hover-bg);
	}

	.shortcut-label {
		font-size: var(--font-size-sm);
		color: var(--color-text-primary);
	}

	.shortcut-keys {
		font-family: var(--font-mono);
		font-size: var(--font-size-xs);
		color: var(--color-text-secondary);
		background: var(--color-surface-sunken);
		padding: var(--space-0_5) var(--space-1_5);
		border-radius: var(--radius-sm);
		border: 1px solid var(--color-border-subtle);
		white-space: nowrap;
	}

	.shortcuts-empty {
		font-size: var(--font-size-sm);
		color: var(--color-text-tertiary);
		text-align: center;
		padding: var(--space-6) 0;
		margin: 0;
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

	@media print {
		.shortcuts-backdrop {
			display: none;
		}

		.shortcuts-panel {
			position: static;
			transform: none;
			max-height: none;
			max-width: none;
			width: 100%;
			box-shadow: none;
			border-radius: 0;
		}

		.shortcuts-search,
		.shortcuts-close {
			display: none;
		}
	}

	@media (prefers-reduced-motion: reduce) {
		.shortcuts-close,
		.shortcuts-search-input {
			transition: none;
		}
	}
</style>
