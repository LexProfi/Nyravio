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
	import { goto } from '$app/navigation';
	import { breakpointStore } from '#lib/stores/breakpoint.svelte.ts';
	import { notificationStore } from './store.svelte.ts';
	import NotificationPanel from './NotificationPanel.svelte';

	let open = $state(false);
	let triggerRef: HTMLButtonElement | undefined = $state(undefined);
	let dropdownRef: HTMLDivElement | undefined = $state(undefined);

	const isMobile = $derived(breakpointStore.isCompact);
	const badgeText = $derived(
		notificationStore.unreadCount > 99 ? '99+' : String(notificationStore.unreadCount)
	);

	function toggle() {
		open = !open;
	}

	function close() {
		open = false;
		triggerRef?.focus();
	}

	function handleNavigate(href: string) {
		goto(href);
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
</script>

<div class="notification-bell">
	<button
		type="button"
		class="bell-trigger"
		bind:this={triggerRef}
		onclick={toggle}
		aria-label="Notifications"
		aria-haspopup="true"
		aria-expanded={open}
	>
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
			<path d="M18 8A6 6 0 0 0 6 8c0 7-3 9-3 9h18s-3-2-3-9" />
			<path d="M13.73 21a2 2 0 0 1-3.46 0" />
		</svg>

		{#if notificationStore.unreadCount > 0}
			<span class="bell-badge" aria-hidden="true">{badgeText}</span>
		{/if}
	</button>

	{#if open}
		<div class="bell-panel-anchor" bind:this={dropdownRef}>
			<NotificationPanel onclose={close} onnavigate={handleNavigate} />
		</div>
	{/if}
</div>

<style>
	.notification-bell {
		position: relative;
	}

	.bell-trigger {
		position: relative;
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
		flex-shrink: 0;
		transition:
			background-color var(--duration-fast) var(--ease-out),
			color var(--duration-fast) var(--ease-out);
	}

	.bell-trigger:hover {
		background-color: var(--color-state-hover-bg);
		color: var(--color-text-primary);
	}

	.bell-trigger:focus-visible {
		outline: 2px solid var(--color-border-focus);
		outline-offset: -2px;
	}

	.bell-badge {
		position: absolute;
		top: 2px;
		right: 2px;
		display: flex;
		align-items: center;
		justify-content: center;
		min-width: 18px;
		height: 18px;
		padding: 0 var(--space-1);
		border-radius: var(--radius-full);
		background-color: var(--color-accent);
		color: var(--color-accent-text);
		font-family: var(--font-sans);
		font-size: var(--font-size-xs);
		font-weight: var(--font-weight-semibold);
		line-height: 1;
		pointer-events: none;
	}

	.bell-panel-anchor {
		position: static;
	}

	@media (prefers-reduced-motion: reduce) {
		.bell-trigger {
			transition: none;
		}
	}
</style>
