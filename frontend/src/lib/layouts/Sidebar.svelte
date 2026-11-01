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
	import Button from '#lib/components/Button.svelte';
	import ConversationList from '#lib/components/ConversationList.svelte';
	import ContextSwitcher from '#lib/components/ContextSwitcher.svelte';
	import { projectStore } from '#lib/projects/store.svelte.ts';
	import { agentTaskStore } from '#lib/agent/store.svelte.ts';
	import { corpusStore } from '#lib/corpus/store.svelte.ts';
	import { searchStore } from '#lib/search/store.svelte.ts';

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

	async function handleLogout() {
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
		await authService.logout();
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
			{#if isOverlay}
				<button class="sidebar-close" onclick={onclose} aria-label="Close navigation">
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
			{:else if isPersistent && oncollapse}
				<button class="sidebar-collapse" onclick={oncollapse} aria-label="Collapse sidebar">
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
						<rect width="18" height="18" x="3" y="3" rx="2" />
						<path d="M9 3v18" />
						<path d="m16 15-3-3 3-3" />
					</svg>
				</button>
			{/if}
		</div>

		<div class="sidebar-actions">
			<div class="sidebar-actions-row">
				<Button variant="primary" fullWidth size="md" onclick={onnewchat}>New conversation</Button>
				<button class="sidebar-search-btn" onclick={onsearch} aria-label="Search conversations">
					<svg
						width="18"
						height="18"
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
			</div>
		</div>

		<div class="sidebar-content">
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
				<div class="sidebar-user">
					<div class="sidebar-user-avatar">
						{authService.user.displayName.charAt(0).toUpperCase()}
					</div>
					<div class="sidebar-user-info">
						<span class="sidebar-user-name">{authService.user.displayName}</span>
						<span class="sidebar-user-role">{authService.user.role}</span>
					</div>
				</div>
			{/if}
			<div class="sidebar-footer-actions">
				<button class="sidebar-action-btn" onclick={handleSettings} aria-label="Settings">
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
					Settings
				</button>
				<button class="sidebar-action-btn" onclick={handleMemory} aria-label="Memory management">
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
						<path d="M12 2a10 10 0 1 0 0 20 10 10 0 0 0 0-20z" />
						<path d="M12 16v-4" />
						<path d="M12 8h.01" />
					</svg>
					Memory
				</button>
				<button class="sidebar-action-btn" onclick={handleCollections} aria-label="Collections">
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
					Collections
				</button>
				<button class="sidebar-action-btn" onclick={handlePrompts} aria-label="Prompt library">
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
					Prompts
				</button>
				<button class="sidebar-action-btn" onclick={handleTasks} aria-label="Agent tasks">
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
					Tasks
				</button>
				<button
					class="sidebar-action-btn"
					onclick={handleArchived}
					aria-label="Archived conversations"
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
					Archived
				</button>
				<button class="sidebar-action-btn" onclick={handleLogout} aria-label="Sign out of Nyravio">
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
					Sign out
				</button>
			</div>
			<div class="sidebar-copyright">Nyravio &mdash; EvaCortex Lab</div>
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
		--sidebar-width: 280px;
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
	}

	.sidebar-compact {
		width: 100%;
	}

	.sidebar-header {
		display: flex;
		align-items: center;
		justify-content: space-between;
		padding: var(--space-4);
		height: var(--space-12);
		flex-shrink: 0;
	}

	.sidebar-close {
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
	.sidebar-close:hover {
		background-color: var(--color-state-hover-bg);
		color: var(--color-text-primary);
	}
	.sidebar-close:focus-visible {
		outline: 2px solid var(--color-border-focus);
		outline-offset: -2px;
	}

	.sidebar-collapse {
		display: flex;
		align-items: center;
		justify-content: center;
		width: var(--space-11);
		height: var(--space-11);
		border-radius: var(--radius-md);
		border: none;
		background: none;
		color: var(--color-text-tertiary);
		cursor: pointer;
		opacity: 0;
		transition:
			opacity var(--duration-fast) var(--ease-out),
			background-color var(--duration-fast) var(--ease-out),
			color var(--duration-fast) var(--ease-out);
	}

	.sidebar:hover .sidebar-collapse,
	.sidebar-collapse:focus-visible {
		opacity: 1;
	}

	.sidebar-collapse:hover {
		background-color: var(--color-state-hover-bg);
		color: var(--color-text-primary);
	}

	.sidebar-collapse:focus-visible {
		outline: 2px solid var(--color-border-focus);
		outline-offset: -2px;
	}

	.sidebar-actions {
		padding: 0 var(--space-3) var(--space-3);
	}

	.sidebar-actions-row {
		display: flex;
		align-items: center;
		gap: var(--space-2);
	}

	.sidebar-search-btn {
		display: flex;
		align-items: center;
		justify-content: center;
		width: var(--space-10);
		height: var(--space-10);
		flex-shrink: 0;
		border-radius: var(--radius-md);
		border: 1px solid var(--color-border-subtle);
		background: var(--color-surface);
		color: var(--color-text-secondary);
		cursor: pointer;
		transition:
			background-color var(--duration-fast) var(--ease-out),
			color var(--duration-fast) var(--ease-out),
			border-color var(--duration-fast) var(--ease-out);
	}

	.sidebar-search-btn:hover {
		background-color: var(--color-state-hover-bg);
		color: var(--color-text-primary);
		border-color: var(--color-border);
	}

	.sidebar-search-btn:focus-visible {
		outline: 2px solid var(--color-border-focus);
		outline-offset: -2px;
	}

	.sidebar-content {
		flex: 1;
		overflow-y: auto;
		min-height: 0;
		scrollbar-gutter: stable;
	}

	.sidebar-footer {
		border-top: 1px solid var(--color-border-subtle);
		padding: var(--space-3);
		display: flex;
		flex-direction: column;
		gap: var(--space-1);
		flex-shrink: 0;
	}

	.sidebar-footer-actions {
		display: flex;
		flex-direction: column;
		margin-top: var(--space-1);
	}

	.sidebar-user {
		display: flex;
		align-items: center;
		gap: var(--space-3);
		padding: var(--space-2);
	}

	.sidebar-user-avatar {
		width: var(--space-8);
		height: var(--space-8);
		border-radius: var(--radius-full);
		background-color: var(--color-accent-subtle-bg);
		color: var(--color-accent);
		display: flex;
		align-items: center;
		justify-content: center;
		font-size: var(--font-size-sm);
		font-weight: var(--font-weight-semibold);
		flex-shrink: 0;
	}

	.sidebar-user-info {
		display: flex;
		flex-direction: column;
		min-width: 0;
	}

	.sidebar-user-name {
		font-size: var(--font-size-sm);
		font-weight: var(--font-weight-medium);
		color: var(--color-text-primary);
		white-space: nowrap;
		overflow: hidden;
		text-overflow: ellipsis;
	}

	.sidebar-user-role {
		font-size: var(--font-size-xs);
		color: var(--color-text-tertiary);
	}

	.sidebar-action-btn {
		display: flex;
		align-items: center;
		gap: var(--space-2);
		padding: var(--space-3) var(--space-3);
		border-radius: var(--radius-md);
		border: none;
		background: none;
		color: var(--color-text-secondary);
		font-size: var(--font-size-sm);
		cursor: pointer;
		width: 100%;
		min-height: var(--space-11);
		transition:
			background-color var(--duration-fast) var(--ease-out),
			color var(--duration-fast) var(--ease-out);
	}
	.sidebar-action-btn:hover {
		background-color: var(--color-state-hover-bg);
		color: var(--color-text-primary);
	}
	.sidebar-action-btn:focus-visible {
		outline: 2px solid var(--color-border-focus);
		outline-offset: -2px;
	}

	.sidebar-copyright {
		text-align: center;
		font-size: var(--font-size-xs);
		color: var(--color-text-disabled);
		padding-top: var(--space-2);
	}

	@media (prefers-reduced-motion: reduce) {
		.sidebar-close,
		.sidebar-collapse,
		.sidebar-action-btn,
		.sidebar-search-btn {
			transition: none;
		}

		.sidebar-collapse {
			opacity: 1;
		}
	}
</style>
