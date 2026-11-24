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
	import { fly, fade } from 'svelte/transition';
	import { goto } from '$app/navigation';
	import { breakpointStore } from '#lib/stores/breakpoint.svelte.ts';
	import { authService } from '#lib/auth/service.svelte.ts';
	import { chatStore } from '#lib/chat/store.svelte.ts';
	import { modelStore } from '#lib/model/store.svelte.ts';
	import { scrollPositionStore } from '#lib/stores/scrollPosition.svelte.ts';
	import { messageRatingsStore } from '#lib/stores/messageRatings.svelte.ts';
	import { eventStore } from '#lib/events/store.svelte.ts';
	import { notificationStore } from '#lib/notifications/store.svelte.ts';
	import { errorStore } from '#lib/errors/store.svelte.ts';
	import { reducedMotionStore } from '#lib/stores/reducedMotion.svelte.ts';
	import { displaySettingsStore } from '#lib/stores/displaySettings.svelte.ts';
	import { fontScaleStore } from '#lib/stores/fontScale.svelte.ts';
	import { shortcutStore } from '#lib/shortcuts/registry.svelte.ts';
	import { paletteHistoryStore } from '#lib/palette/history.svelte.ts';
	import { commandStore } from '#lib/palette/commands.svelte.ts';
	import { chatSearchStore } from '#lib/chat/search.svelte.ts';
	import { memoryStore } from '#lib/memory/store.svelte.ts';
	import { personalToolServerStore } from '#lib/personalToolServers/store.svelte.ts';
	import { promptLibraryStore } from '#lib/promptLibrary/store.svelte.ts';
	import { artifactStore } from '#lib/artifact/store.svelte.ts';
	import { composerBridge } from '#lib/artifact/composer-bridge.svelte.ts';
	import ConversationList from '#lib/components/ConversationList.svelte';
	import ContextSwitcher from '#lib/components/ContextSwitcher.svelte';
	import { projectStore } from '#lib/projects/store.svelte.ts';
	import { agentTaskStore } from '#lib/agent/store.svelte.ts';
	import { corpusStore } from '#lib/corpus/store.svelte.ts';
	import { searchStore } from '#lib/search/store.svelte.ts';
	import { uploadStore } from '#lib/upload/store.svelte.ts';
	import { autocompleteStore } from '#lib/chat/autocomplete.svelte.ts';
	import { preferencesStore } from '#lib/stores/preferences.svelte.ts';
	import { sttStore } from '#lib/stt/store.svelte.ts';
	import { onboardingStore } from '#lib/onboarding/store.svelte.ts';
	import { clearAllDrafts } from '#lib/chat/draftStore.svelte.ts';
	import { folderStore } from '#lib/folders/store.svelte.ts';
	import FolderTree from '#lib/components/FolderTree.svelte';

	interface Props {
		open: boolean;
		collapsed?: boolean;
		onclose: () => void;
		oncollapse?: () => void;
		onnewchat: () => void;
		onsearch: () => void;
		onthreadselect: (threadId: string) => void;
		onnewproject: () => void;
		onprojectselect?: (projectId: string) => void;
	}

	let {
		open,
		collapsed = false,
		onclose,
		oncollapse,
		onnewchat,
		onsearch,
		onthreadselect,
		onnewproject,
		onprojectselect
	}: Props = $props();

	const isPersistent = $derived(breakpointStore.hasPersistentSidebar);
	const isVisible = $derived(isPersistent ? !collapsed : open);
	const isOverlay = $derived(!isPersistent && open);
	const isCompact = $derived(breakpointStore.isCompact);
	const motionDuration = $derived(reducedMotionStore.active ? 0 : 150);
	const slideDuration = $derived(reducedMotionStore.active ? 0 : 200);
	let sidebarEl: HTMLElement | undefined = $state();
	let restoreFocusTo: HTMLElement | null = null;
	$effect(() => {
		if (!isOverlay) return;
		restoreFocusTo = document.activeElement instanceof HTMLElement ? document.activeElement : null;
		requestAnimationFrame(() => sidebarEl?.querySelector<HTMLElement>('button')?.focus());
		return () => {
			restoreFocusTo?.focus();
			restoreFocusTo = null;
		};
	});

	async function handleLogout() {
		// logout() synchronously calls clearSession() → advanceSession(), which
		// increments the session generation and aborts the session AbortController.
		// This immediately invalidates all session guards and cancels in-flight
		// fetch requests. The server logout call is best-effort and awaited after.
		await authService.logout();
		eventStore.clearOnLogout();
		notificationStore.clearOnLogout();
		errorStore.clearOnLogout();
		chatStore.clearOnLogout();
		modelStore.clearOnLogout();
		scrollPositionStore.clearAll();
		messageRatingsStore.clearAll();
		reducedMotionStore.clearOnLogout();
		displaySettingsStore.clearOnLogout();
		fontScaleStore.clearOnLogout();
		shortcutStore.clearOnLogout();
		paletteHistoryStore.clearOnLogout();
		commandStore.clearOnLogout();
		chatSearchStore.clearOnLogout();
		memoryStore.clearOnLogout();
		personalToolServerStore.clearOnLogout();
		promptLibraryStore.clearOnLogout();
		artifactStore.clearOnLogout();
		composerBridge.clearOnLogout();
		projectStore.clearOnLogout();
		agentTaskStore.clearOnLogout();
		corpusStore.clearOnLogout();
		searchStore.clearOnLogout();
		uploadStore.clearOnLogout();
		autocompleteStore.clearOnLogout();
		preferencesStore.clearOnLogout();
		sttStore.clearOnLogout();
		onboardingStore.clearOnLogout();
		folderStore.clearOnLogout();
		clearAllDrafts();
		window.location.href = '/login';
	}

	function handleSettings() {
		goto('/settings');
		if (isOverlay) onclose();
	}

	function handleMemory() {
		goto('/memory');
		if (isOverlay) onclose();
	}

	function handleArchived() {
		goto('/archived');
		if (isOverlay) onclose();
	}

	function handlePrompts() {
		goto('/prompts');
		if (isOverlay) onclose();
	}

	function handleCollections() {
		goto('/collections');
		if (isOverlay) onclose();
	}

	function handleTasks() {
		goto('/tasks');
		if (isOverlay) onclose();
	}

	function handleKeydown(e: KeyboardEvent) {
		if (isOverlay && e.key === 'Tab' && sidebarEl) {
			const elements = Array.from(
				sidebarEl.querySelectorAll<HTMLElement>(
					'button:not(:disabled), input:not(:disabled), a[href], [tabindex]:not([tabindex="-1"])'
				)
			).filter((el) => el.getClientRects().length > 0);
			const first = elements[0],
				last = elements[elements.length - 1];
			if (
				first &&
				last &&
				(e.shiftKey ? document.activeElement === first : document.activeElement === last)
			) {
				e.preventDefault();
				(e.shiftKey ? last : first).focus();
			}
			return;
		}
		if (e.key === 'Escape' && isOverlay) {
			onclose();
		}
	}
</script>

<svelte:window onkeydown={handleKeydown} />

{#if isOverlay}
	<div
		class="sidebar-backdrop"
		onclick={onclose}
		role="presentation"
		transition:fade={{ duration: motionDuration }}
	></div>
{/if}

{#if isVisible}
	<nav
		bind:this={sidebarEl}
		class="sidebar"
		class:sidebar-overlay={isOverlay}
		class:sidebar-compact={isCompact && isOverlay}
		aria-label="Main navigation"
		aria-modal={isOverlay ? 'true' : undefined}
		role={isOverlay ? 'dialog' : undefined}
		transition:fly={{ x: -280, duration: isOverlay || isPersistent ? slideDuration : 0 }}
	>
		<div class="sidebar-header">
			<ContextSwitcher {onnewproject} {onprojectselect} />
			<div class="header-controls">
				<button class="header-icon-btn" onclick={onsearch} aria-label="Search conversations">
					<svg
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
						<circle cx="11" cy="11" r="8" /><line x1="21" y1="21" x2="16.65" y2="16.65" />
					</svg>
				</button>
				{#if isOverlay}
					<button class="header-icon-btn" onclick={onclose} aria-label="Close navigation">
						<svg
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
							<line x1="18" y1="6" x2="6" y2="18" />
							<line x1="6" y1="6" x2="18" y2="18" />
						</svg>
					</button>
				{:else if isPersistent && oncollapse}
					<button
						class="header-icon-btn collapse-btn"
						onclick={oncollapse}
						aria-label="Collapse sidebar"
					>
						<svg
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
							<rect width="18" height="18" x="3" y="3" rx="2" />
							<path d="M9 3v18" />
							<path d="m16 15-3-3 3-3" />
						</svg>
					</button>
				{/if}
			</div>
		</div>

		<div class="sidebar-nav">
			<button class="nav-item" onclick={onnewchat}>
				<svg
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
					<path d="M17 3a2.85 2.83 0 1 1 4 4L7.5 20.5 2 22l1.5-5.5Z" />
					<path d="m15 5 4 4" />
				</svg>
				<span>New chat</span>
			</button>
			<button class="nav-item" onclick={handleCollections}>
				<svg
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
						d="M20 20a2 2 0 0 0 2-2V8a2 2 0 0 0-2-2h-7.9a2 2 0 0 1-1.69-.9L9.6 3.9A2 2 0 0 0 7.93 3H4a2 2 0 0 0-2 2v13a2 2 0 0 0 2 2z"
					/>
				</svg>
				<span>Collections</span>
			</button>
			<button class="nav-item" onclick={handlePrompts}>
				<svg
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
					<path d="M15 6v12a3 3 0 1 0 3-3H6a3 3 0 1 0 3 3V6a3 3 0 1 0-3 3h12a3 3 0 1 0-3-3" />
				</svg>
				<span>Prompts</span>
			</button>
			<div class="nav-divider"></div>
			<button class="nav-item" onclick={handleTasks}>
				<svg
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
					<rect x="3" y="3" width="18" height="18" rx="2" />
					<path d="M9 12l2 2 4-4" />
				</svg>
				<span>Tasks</span>
			</button>
			<button class="nav-item" onclick={handleMemory}>
				<svg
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
						d="M21.2 8.4c.5.38.8.97.8 1.6v10a2 2 0 0 1-2 2H4a2 2 0 0 1-2-2V10a2 2 0 0 1 .8-1.6l8-6a2 2 0 0 1 2.4 0l8 6Z"
					/>
					<path d="m22 10-8.97 5.7a1.94 1.94 0 0 1-2.06 0L2 10" />
				</svg>
				<span>Memory</span>
			</button>
		</div>

		<div class="sidebar-content">
			<FolderTree
				activeThreadId={chatStore.activeThreadId}
				onthreadselect={(threadId) => {
					onthreadselect(threadId);
					if (isOverlay) onclose();
				}}
			/>
			<ConversationList
				activeThreadId={chatStore.activeThreadId}
				projectId={projectStore.activeContext.type === 'project'
					? projectStore.activeContext.projectId
					: null}
				onselect={(threadId) => {
					onthreadselect(threadId);
					if (isOverlay) onclose();
				}}
			/>
		</div>

		<div class="sidebar-footer">
			{#if authService.user}
				<div class="footer-user">
					<div class="footer-avatar">
						{#if authService.avatarBlobUrl}
							<img src={authService.avatarBlobUrl} alt="" class="footer-avatar-img" />
						{:else}
							{authService.user.displayName.charAt(0).toUpperCase()}
						{/if}
					</div>
					<span class="footer-name">{authService.user.displayName}</span>
				</div>
			{/if}
			<div class="footer-actions">
				<button
					class="footer-icon-btn"
					onclick={handleArchived}
					aria-label="Archived conversations"
					title="Archived"
				>
					<svg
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
						<rect width="20" height="5" x="2" y="3" rx="1" />
						<path d="M4 8v11a2 2 0 0 0 2 2h12a2 2 0 0 0 2-2V8" />
						<path d="M10 12h4" />
					</svg>
				</button>
				<button
					class="footer-icon-btn"
					onclick={handleSettings}
					aria-label="Settings"
					title="Settings"
				>
					<svg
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
							d="M12.22 2h-.44a2 2 0 0 0-2 2v.18a2 2 0 0 1-1 1.73l-.43.25a2 2 0 0 1-2 0l-.15-.08a2 2 0 0 0-2.73.73l-.22.38a2 2 0 0 0 .73 2.73l.15.1a2 2 0 0 1 1 1.72v.51a2 2 0 0 1-1 1.74l-.15.09a2 2 0 0 0-.73 2.73l.22.38a2 2 0 0 0 2.73.73l.15-.08a2 2 0 0 1 2 0l.43.25a2 2 0 0 1 1 1.73V20a2 2 0 0 0 2 2h.44a2 2 0 0 0 2-2v-.18a2 2 0 0 1 1-1.73l.43-.25a2 2 0 0 1 2 0l.15.08a2 2 0 0 0 2.73-.73l.22-.39a2 2 0 0 0-.73-2.73l-.15-.08a2 2 0 0 1-1-1.74v-.5a2 2 0 0 1 1-1.74l.15-.09a2 2 0 0 0 .73-2.73l-.22-.38a2 2 0 0 0-2.73-.73l-.15.08a2 2 0 0 1-2 0l-.43-.25a2 2 0 0 1-1-1.73V4a2 2 0 0 0-2-2z"
						/>
						<circle cx="12" cy="12" r="3" />
					</svg>
				</button>
				<button
					class="footer-icon-btn footer-icon-btn--danger"
					onclick={handleLogout}
					aria-label="Sign out"
					title="Sign out"
				>
					<svg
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
						<path d="M9 21H5a2 2 0 0 1-2-2V5a2 2 0 0 1 2-2h4" />
						<polyline points="16 17 21 12 16 7" />
						<line x1="21" y1="12" x2="9" y2="12" />
					</svg>
				</button>
			</div>
			<span class="footer-byline"
				>Developed by <a
					href="https://evacortex.ai"
					target="_blank"
					rel="noopener noreferrer"
					class="footer-byline-link">EvaCortex Lab</a
				></span
			>
		</div>
	</nav>
{/if}

<style>
	.sidebar-backdrop {
		position: fixed;
		inset: 0;
		background-color: var(--color-overlay);
		z-index: calc(var(--z-modal) - 1);
		backdrop-filter: blur(var(--blur-sm));
	}

	.sidebar {
		--sidebar-width: 336px;
		display: flex;
		flex-direction: column;
		width: var(--sidebar-width);
		height: 100%;
		background-color: var(--color-surface);
		border-right: 1px solid var(--color-border-subtle);
		flex-shrink: 0;
	}

	.sidebar-overlay {
		position: fixed;
		top: 0;
		left: 0;
		bottom: 0;
		z-index: var(--z-modal);
		box-shadow: var(--shadow-lg);
		padding-top: env(safe-area-inset-top, 0px);
		padding-left: env(safe-area-inset-left, 0px);
	}

	.sidebar-compact {
		width: 100%;
	}

	/* ── Header ── */

	.sidebar-header {
		display: flex;
		align-items: center;
		justify-content: space-between;
		padding: var(--space-3) var(--space-3) var(--space-2);
		flex-shrink: 0;
	}

	.header-controls {
		display: flex;
		align-items: center;
		gap: var(--space-0_5);
		flex-shrink: 0;
	}

	.header-icon-btn {
		display: flex;
		align-items: center;
		justify-content: center;
		width: var(--space-8);
		height: var(--space-8);
		border-radius: var(--radius-md);
		border: none;
		background: none;
		color: var(--color-text-tertiary);
		cursor: pointer;
		transition:
			background-color var(--duration-fast) var(--ease-out),
			color var(--duration-fast) var(--ease-out);
	}

	.header-icon-btn:hover {
		background-color: var(--color-state-hover-bg);
		color: var(--color-text-primary);
	}

	.header-icon-btn:focus-visible {
		outline: 2px solid var(--color-border-focus);
		outline-offset: -2px;
	}

	.collapse-btn {
		opacity: 0;
	}

	.sidebar:hover .collapse-btn,
	.collapse-btn:focus-visible {
		opacity: 1;
	}

	/* ── Navigation ── */

	.sidebar-nav {
		display: flex;
		flex-direction: column;
		padding: var(--space-1) var(--space-2);
		flex-shrink: 0;
	}

	.nav-item {
		display: flex;
		align-items: center;
		gap: var(--space-2_5);
		padding: var(--space-2) var(--space-3);
		border-radius: var(--radius-md);
		border: none;
		background: none;
		color: var(--color-text-secondary);
		font-family: inherit;
		font-size: var(--font-size-sm);
		cursor: pointer;
		width: 100%;
		text-align: left;
		transition:
			background-color var(--duration-fast) var(--ease-out),
			color var(--duration-fast) var(--ease-out);
	}

	.nav-item:hover {
		background-color: var(--color-state-hover-bg);
		color: var(--color-text-primary);
	}

	.nav-item:focus-visible {
		outline: 2px solid var(--color-border-focus);
		outline-offset: -2px;
	}

	.nav-divider {
		height: 1px;
		background: var(--color-border-subtle);
		margin: var(--space-1) var(--space-2_5);
	}

	/* ── Conversation list ── */

	.sidebar-content {
		flex: 1;
		overflow-y: auto;
		min-height: 0;
		scrollbar-gutter: stable;
	}

	/* ── Footer ── */

	.sidebar-footer {
		display: flex;
		flex-wrap: wrap;
		align-items: center;
		gap: var(--space-2);
		padding: var(--space-2) var(--space-3) max(var(--space-2), env(safe-area-inset-bottom, 0px));
		border-top: 1px solid var(--color-border-subtle);
		flex-shrink: 0;
	}

	.footer-user {
		display: flex;
		align-items: center;
		gap: var(--space-2);
		flex: 1;
		min-width: 0;
	}

	.footer-avatar {
		width: var(--space-7);
		height: var(--space-7);
		border-radius: var(--radius-full);
		background-color: var(--color-accent-subtle-bg);
		color: var(--color-accent);
		display: flex;
		align-items: center;
		justify-content: center;
		font-size: var(--font-size-xs);
		font-weight: var(--font-weight-semibold);
		flex-shrink: 0;
		overflow: hidden;
	}

	.footer-avatar-img {
		width: 100%;
		height: 100%;
		object-fit: cover;
	}

	.footer-name {
		font-size: var(--font-size-sm);
		color: var(--color-text-primary);
		white-space: nowrap;
		overflow: hidden;
		text-overflow: ellipsis;
	}

	.footer-actions {
		display: flex;
		align-items: center;
		gap: var(--space-1);
		flex-shrink: 0;
	}

	.footer-icon-btn {
		display: flex;
		align-items: center;
		justify-content: center;
		width: var(--space-8);
		height: var(--space-8);
		border-radius: var(--radius-md);
		border: none;
		background: none;
		color: var(--color-text-tertiary);
		cursor: pointer;
		transition:
			background-color var(--duration-fast) var(--ease-out),
			color var(--duration-fast) var(--ease-out);
	}

	.footer-icon-btn:hover {
		background-color: var(--color-state-hover-bg);
		color: var(--color-text-primary);
	}

	.footer-icon-btn--danger:hover {
		color: var(--color-feedback-error-fg);
	}

	.footer-icon-btn:focus-visible {
		outline: 2px solid var(--color-border-focus);
		outline-offset: -2px;
	}

	.footer-byline {
		width: 100%;
		font-size: var(--font-size-xs);
		color: var(--color-text-tertiary);
		text-align: center;
		padding-top: var(--space-0_5);
	}

	.footer-byline-link {
		color: var(--color-text-tertiary);
		text-decoration: underline;
		text-underline-offset: 2px;
	}

	.footer-byline-link:hover {
		color: var(--color-accent);
	}

	@media (prefers-reduced-motion: reduce) {
		.header-icon-btn,
		.nav-item,
		.footer-icon-btn {
			transition: none;
		}

		.collapse-btn {
			opacity: 1;
		}
	}
</style>
