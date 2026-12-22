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
	import ModelPicker from '#lib/components/ModelPicker.svelte';
	import { page } from '$app/state';
	import ContextUsageIndicator from '#lib/components/ContextUsageIndicator.svelte';
	import ActiveTaskIndicator from '#lib/components/ActiveTaskIndicator.svelte';
	import ConnectionIndicator from '#lib/notifications/ConnectionIndicator.svelte';
	import NotificationBell from '#lib/notifications/NotificationBell.svelte';
	import { goto } from '$app/navigation';
	import { chatStore } from '#lib/chat/store.svelte.ts';
	import { modelStore } from '#lib/model/store.svelte.ts';
	import { projectStore } from '#lib/projects/store.svelte.ts';

	interface Props {
		ontogglesidebar: () => void;
		sidebaropen?: boolean;
	}

	let { ontogglesidebar, sidebaropen = false }: Props = $props();

	const contextWindow = $derived.by(() => {
		if (modelStore.selectedModel) return modelStore.selectedModel.contextWindow;
		if (modelStore.isAutoMode && modelStore.autoResolvedModelId) {
			const resolved = modelStore.models.find((m) => m.id === modelStore.autoResolvedModelId);
			if (resolved) return resolved.contextWindow;
		}
		if (modelStore.personalDefaultModel) return modelStore.personalDefaultModel.contextWindow;
		return modelStore.defaultModel?.contextWindow ?? null;
	});

	const projectContext = $derived(
		projectStore.activeContext.type === 'project' ? projectStore.activeContext : null
	);

	function handleLeaveProject() {
		projectStore.setContext({ type: 'personal' });
		goto('/');
	}

	function handleProjectClick() {
		if (projectContext) {
			goto(`/projects/${projectContext.projectId}`);
		}
	}
</script>

<header class="app-header">
	<button
		class="header-toggle"
		onclick={ontogglesidebar}
		aria-label={sidebaropen ? 'Close navigation' : 'Open navigation'}
		aria-expanded={sidebaropen}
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
			<line x1="3" y1="12" x2="21" y2="12" />
			<line x1="3" y1="6" x2="21" y2="6" />
			<line x1="3" y1="18" x2="21" y2="18" />
		</svg>
	</button>

	{#if projectContext}
		<div class="project-pill">
			<button class="pill-link" onclick={handleProjectClick} title={projectContext.projectName}>
				<svg
					class="pill-icon"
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
					<path
						d="M20 20a2 2 0 0 0 2-2V8a2 2 0 0 0-2-2h-7.9a2 2 0 0 1-1.69-.9L9.6 3.9A2 2 0 0 0 7.93 3H4a2 2 0 0 0-2 2v13a2 2 0 0 0 2 2Z"
					/>
				</svg>
				<span class="pill-name">{projectContext.projectName}</span>
			</button>
			<button class="pill-close" onclick={handleLeaveProject} aria-label="Leave project context">
				<svg
					width="12"
					height="12"
					viewBox="0 0 24 24"
					fill="none"
					stroke="currentColor"
					stroke-width="2.5"
					stroke-linecap="round"
					stroke-linejoin="round"
					aria-hidden="true"
				>
					<path d="M18 6 6 18" />
					<path d="m6 6 12 12" />
				</svg>
			</button>
		</div>
	{:else}
		<span class="header-brand">
			<svg class="header-logo" width="18" height="18" viewBox="0 0 32 32" aria-hidden="true">
				<rect width="32" height="32" rx="7" fill="var(--color-accent-emphasis)" />
				<path
					d="M10 22V10l12 12V10"
					stroke="#fff"
					stroke-width="2.5"
					stroke-linecap="round"
					stroke-linejoin="round"
					fill="none"
				/>
			</svg>
			<span class="header-title">Nyravio</span>
		</span>
	{/if}

	<div class="header-details">
		{#if page.url.pathname !== '/'}
			<ModelPicker />
		{/if}

		<ContextUsageIndicator usage={chatStore.lastUsage} {contextWindow} />

		{#if chatStore.activeTaskId && chatStore.activeTaskState}
			<ActiveTaskIndicator
				taskState={chatStore.activeTaskState}
				stepCount={chatStore.taskSteps.length}
			/>
		{/if}
	</div>
	<div class="header-spacer"></div>

	<ConnectionIndicator />
	<NotificationBell />
</header>

<style>
	.app-header {
		position: relative;
		display: flex;
		align-items: center;
		min-height: calc(var(--space-12) + env(safe-area-inset-top, 0px));
		padding: env(safe-area-inset-top, 0px) max(var(--space-3), env(safe-area-inset-right, 0px)) 0
			max(var(--space-3), env(safe-area-inset-left, 0px));
		border-bottom: 1px solid var(--color-border-subtle);
		background-color: var(--color-surface);
		flex-shrink: 0;
		gap: var(--space-2);
	}

	.header-details {
		display: flex;
		align-items: center;
		gap: var(--space-2);
		min-width: 0;
	}
	@media (max-width: 767px) {
		.app-header {
			flex-wrap: wrap;
			row-gap: 0;
		}
		.header-details {
			order: 1;
			flex-wrap: wrap;
			max-width: 100%;
		}
		.project-pill {
			flex: 1 1 8rem;
		}
	}
	.header-toggle {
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
	.header-toggle:hover {
		background-color: var(--color-state-hover-bg);
		color: var(--color-text-primary);
	}
	.header-toggle:focus-visible {
		outline: 2px solid var(--color-border-focus);
		outline-offset: -2px;
	}

	.header-brand {
		display: flex;
		align-items: center;
		gap: var(--space-1_5);
	}

	.header-logo {
		flex-shrink: 0;
	}

	.header-title {
		font-size: var(--font-size-sm);
		font-weight: var(--font-weight-semibold);
		color: var(--color-text-primary);
	}

	.project-pill {
		display: flex;
		align-items: center;
		background: var(--color-accent-subtle-bg);
		border-radius: var(--radius-full);
		max-width: 200px;
		min-width: 0;
	}

	.pill-link {
		display: flex;
		align-items: center;
		gap: var(--space-1_5);
		padding: var(--space-1) 0 var(--space-1) var(--space-2);
		border: none;
		background: none;
		border-radius: var(--radius-full) 0 0 var(--radius-full);
		cursor: pointer;
		font-family: var(--font-sans);
		overflow: hidden;
		transition: background-color var(--duration-fast) var(--ease-out);
	}

	.pill-link:hover {
		background: var(--color-state-hover-bg);
	}

	.pill-link:focus-visible {
		outline: 2px solid var(--color-border-focus);
		outline-offset: 2px;
	}

	.pill-icon {
		flex-shrink: 0;
		color: var(--color-accent);
	}

	.pill-name {
		font-size: var(--font-size-xs);
		font-weight: var(--font-weight-medium);
		color: var(--color-accent);
		white-space: nowrap;
		overflow: hidden;
		text-overflow: ellipsis;
	}

	.pill-close {
		display: flex;
		align-items: center;
		justify-content: center;
		width: var(--space-11);
		height: var(--space-11);
		border: none;
		background: none;
		border-radius: var(--radius-full);
		color: var(--color-accent);
		cursor: pointer;
		flex-shrink: 0;
		transition:
			background-color var(--duration-fast) var(--ease-out),
			color var(--duration-fast) var(--ease-out);
	}

	.pill-close:hover {
		background: var(--color-accent-subtle-bg);
		color: var(--color-text-primary);
	}

	.pill-close:focus-visible {
		outline: 2px solid var(--color-border-focus);
		outline-offset: -2px;
	}

	.header-spacer {
		flex: 1;
	}

	@media (prefers-reduced-motion: reduce) {
		.header-toggle,
		.pill-link,
		.pill-close {
			transition: none;
		}
	}
</style>
