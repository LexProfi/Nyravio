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
	import { tick } from 'svelte';
	import { fade, fly } from 'svelte/transition';
	import { breakpointStore } from '#lib/stores/breakpoint.svelte.ts';
	import { reducedMotionStore } from '#lib/stores/reducedMotion.svelte.ts';
	import { notificationStore } from './store.svelte.ts';
	import NotificationItem from './NotificationItem.svelte';

	interface Props {
		onclose: () => void;
		onnavigate?: (href: string) => void;
	}

	let { onclose, onnavigate }: Props = $props();

	const isMobile = $derived(breakpointStore.isCompact);

	let filter = $state<'all' | 'unread'>('all');

	const filtered = $derived(
		filter === 'unread'
			? notificationStore.visible.filter((n) => !n.read)
			: notificationStore.visible
	);

	const reducedMotion = $derived(reducedMotionStore.active);

	let listEl = $state<HTMLElement>();
	let allFilterButton = $state<HTMLButtonElement>();
	let unreadFilterButton = $state<HTMLButtonElement>();

	function listItems(): HTMLElement[] {
		return listEl ? Array.from(listEl.querySelectorAll<HTMLElement>('[role="listitem"]')) : [];
	}

	// When the focused notification leaves the list (for example, it is marked as
	// read while the Unread filter is active), keep keyboard focus inside the panel:
	// move it to the notification that took its place, or to the active filter
	// button when the list is now empty.
	// $effect.pre runs before the DOM is updated, so the focused item is still
	// rendered; tick() then waits for the update before restoring focus.
	$effect.pre(() => {
		const nextCount = filtered.length;

		const focusedIndex = listItems().findIndex((item) => item.contains(document.activeElement));
		if (focusedIndex === -1) return;

		tick().then(() => {
			const focusLost = !document.activeElement || document.activeElement === document.body;
			if (!focusLost) return;

			const next = listItems()[Math.min(focusedIndex, nextCount - 1)];
			const target =
				next?.querySelector<HTMLElement>('button') ??
				(filter === 'unread' ? unreadFilterButton : allFilterButton);
			target?.focus();
		});
	});

	function handleKeydown(e: KeyboardEvent) {
		if (e.key === 'Escape') {
			e.preventDefault();
			onclose();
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

	function handleNavigate(href: string) {
		onclose();
		onnavigate?.(href);
	}

	function autofocus(node: HTMLElement) {
		node.focus();
	}
</script>

<svelte:window onkeydown={handleKeydown} />

{#snippet filterBar()}
	<div class="panel-filters" role="group" aria-label="Filter notifications">
		<button
			type="button"
			class="panel-filter"
			bind:this={allFilterButton}
			aria-pressed={filter === 'all'}
			onclick={() => (filter = 'all')}
		>
			All
		</button>

		<button
			type="button"
			class="panel-filter"
			bind:this={unreadFilterButton}
			aria-pressed={filter === 'unread'}
			onclick={() => (filter = 'unread')}
		>
			Unread
		</button>
	</div>
{/snippet}

{#snippet notificationList()}
	<div class="panel-body" role="list" aria-label="Notification list" bind:this={listEl}>
		{#if filtered.length === 0}
			<div class="panel-empty">
				{filter === 'unread' ? 'No unread notifications' : 'No notifications'}
			</div>
		{:else}
			{#each filtered as notification (notification.id)}
				<NotificationItem {notification} onnavigate={handleNavigate} />
			{/each}
		{/if}
	</div>
{/snippet}

{#if isMobile}
	<div
		class="panel-backdrop"
		onclick={onclose}
		role="presentation"
		transition:fade={{ duration: reducedMotion ? 0 : 150 }}
	></div>
	<div
		class="panel-sheet"
		role="dialog"
		aria-label="Notifications"
		aria-modal="true"
		tabindex="-1"
		onkeydown={handleSheetKeydown}
		use:autofocus
		transition:fly={{ y: 300, duration: reducedMotion ? 0 : 200 }}
	>
		<div class="panel-header">
			<span class="panel-title">Notifications</span>
			<div class="panel-header-actions">
				{#if notificationStore.unreadCount > 0}
					<button
						type="button"
						class="panel-mark-read"
						onclick={() => notificationStore.markAllRead()}
					>
						Mark all read
					</button>
				{/if}
				<button type="button" class="panel-close" onclick={onclose} aria-label="Close">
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
		</div>

		{@render filterBar()}
		{@render notificationList()}
	</div>
{:else}
	<div
		class="panel-dropdown"
		role="dialog"
		aria-label="Notifications"
		tabindex="-1"
		onkeydown={handleSheetKeydown}
		use:autofocus
	>
		<div class="panel-header">
			<span class="panel-title">Notifications</span>
			{#if notificationStore.unreadCount > 0}
				<button
					type="button"
					class="panel-mark-read"
					onclick={() => notificationStore.markAllRead()}
				>
					Mark all read
				</button>
			{/if}
		</div>

		{@render filterBar()}
		{@render notificationList()}
	</div>
{/if}

<style>
	.panel-backdrop {
		position: fixed;
		inset: 0;
		background-color: var(--color-overlay);
		z-index: calc(var(--z-modal) - 1);
		backdrop-filter: blur(var(--blur-sm));
	}

	.panel-sheet {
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

	.panel-dropdown {
		position: absolute;
		top: calc(100% + var(--space-1));
		right: 0;
		width: 380px;
		max-height: min(480px, 70vh);
		display: flex;
		flex-direction: column;
		background: var(--color-surface-elevated);
		border: 1px solid var(--color-border-subtle);
		border-radius: var(--radius-lg);
		box-shadow: var(--shadow-lg);
		z-index: var(--z-dropdown);
		overflow: hidden;
	}

	.panel-header {
		display: flex;
		align-items: center;
		justify-content: space-between;
		padding: var(--space-3) var(--space-4);
		border-bottom: 1px solid var(--color-border-subtle);
		flex-shrink: 0;
	}

	.panel-header-actions {
		display: flex;
		align-items: center;
		gap: var(--space-2);
	}

	.panel-title {
		font-size: var(--font-size-base);
		font-weight: var(--font-weight-semibold);
		color: var(--color-text-primary);
	}

	.panel-mark-read {
		padding: var(--space-1) var(--space-2);
		border: none;
		background: none;
		color: var(--color-accent);
		font-family: var(--font-sans);
		font-size: var(--font-size-xs);
		font-weight: var(--font-weight-medium);
		cursor: pointer;
		border-radius: var(--radius-sm);
		transition:
			background-color var(--duration-fast) var(--ease-out),
			color var(--duration-fast) var(--ease-out);
	}

	.panel-mark-read:hover {
		background-color: var(--color-state-hover-bg);
	}

	.panel-mark-read:focus-visible {
		outline: 2px solid var(--color-border-focus);
		outline-offset: -2px;
	}

	.panel-filters {
		display: flex;
		gap: var(--space-1);
		padding: var(--space-2) var(--space-4);
		border-bottom: 1px solid var(--color-border-subtle);
		flex-shrink: 0;
	}

	.panel-filter {
		padding: var(--space-1) var(--space-2);
		border: none;
		background: none;
		color: var(--color-text-secondary);
		font-family: var(--font-sans);
		font-size: var(--font-size-xs);
		font-weight: var(--font-weight-medium);
		border-radius: var(--radius-sm);
		cursor: pointer;
		transition:
			background-color var(--duration-fast) var(--ease-out),
			color var(--duration-fast) var(--ease-out);
	}

	.panel-filter:hover {
		background-color: var(--color-state-hover-bg);
		color: var(--color-text-primary);
	}

	.panel-filter[aria-pressed='true'] {
		background-color: var(--color-state-selected-bg);
		color: var(--color-accent);
	}

	.panel-filter:focus-visible {
		outline: 2px solid var(--color-border-focus);
		outline-offset: -2px;
	}

	.panel-close {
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

	.panel-close:hover {
		background-color: var(--color-state-hover-bg);
		color: var(--color-text-primary);
	}

	.panel-close:focus-visible {
		outline: 2px solid var(--color-border-focus);
		outline-offset: -2px;
	}

	.panel-body {
		flex: 1;
		overflow-y: auto;
		padding: var(--space-1);
	}

	.panel-empty {
		display: flex;
		align-items: center;
		justify-content: center;
		padding: var(--space-8);
		color: var(--color-text-tertiary);
		font-size: var(--font-size-sm);
	}

	@media (prefers-reduced-motion: reduce) {
		.panel-mark-read,
		.panel-close,
		.panel-filter {
			transition: none;
		}
	}
</style>
