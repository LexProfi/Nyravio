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
	import type { ProjectSummary } from '#lib/projects/types.ts';
	import { authService } from '#lib/auth/service.svelte.ts';

	let {
		project,
		onback
	}: {
		project: ProjectSummary;
		onback: () => void;
	} = $props();

	const isOwner = $derived(authService.user?.id === project.ownerId);
</script>

<div class="project-header">
	<nav class="breadcrumb" aria-label="Navigation">
		<button class="breadcrumb-link" onclick={onback}>Projects</button>
		<svg
			class="breadcrumb-separator"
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
			<path d="m9 18 6-6-6-6" />
		</svg>
		<span class="breadcrumb-current">{project.name}</span>
	</nav>

	<div class="header-main">
		<div class="header-title-row">
			<h1 class="project-name">{project.name}</h1>
			{#if isOwner}
				<span class="owner-badge">Owner</span>
			{/if}
			{#if project.archived}
				<span class="archived-badge">Archived</span>
			{/if}
		</div>
		{#if project.description}
			<p class="project-description">{project.description}</p>
		{/if}
		<div class="project-meta">
			<span class="meta-item">
				{project.memberCount}
				{project.memberCount === 1 ? 'member' : 'members'}
			</span>
		</div>
	</div>
</div>

<style>
	.project-header {
		overflow-wrap: anywhere;
		display: flex;
		flex-direction: column;
		gap: var(--space-4);
		padding-bottom: var(--space-4);
		border-bottom: 1px solid var(--color-border-subtle);
	}

	.breadcrumb {
		display: flex;
		align-items: center;
		gap: var(--space-1);
	}

	.breadcrumb-link {
		flex-shrink: 0;
		font-size: var(--font-size-sm);
		color: var(--color-text-tertiary);
		background: none;
		border: none;
		cursor: pointer;
		padding: 0;
		font-family: var(--font-sans);
		transition: color var(--duration-fast) var(--ease-out);
	}

	.breadcrumb-link:hover {
		color: var(--color-accent);
	}

	.breadcrumb-link:focus-visible {
		outline: 2px solid var(--color-border-focus);
		outline-offset: 2px;
		border-radius: var(--radius-sm);
	}

	.breadcrumb-separator {
		color: var(--color-text-disabled);
		flex-shrink: 0;
	}

	.breadcrumb-current {
		font-size: var(--font-size-sm);
		color: var(--color-text-secondary);
		white-space: nowrap;
		overflow: hidden;
		text-overflow: ellipsis;
	}

	.header-main {
		display: flex;
		flex-direction: column;
		gap: var(--space-2);
	}

	.header-title-row {
		display: flex;
		align-items: center;
		gap: var(--space-3);
		flex-wrap: wrap;
	}

	.project-name {
		font-size: var(--font-size-xl);
		font-weight: var(--font-weight-semibold);
		color: var(--color-text-primary);
		margin: 0;
	}

	.owner-badge {
		font-size: var(--font-size-xs);
		font-weight: var(--font-weight-medium);
		color: var(--color-accent);
		background: var(--color-accent-subtle-bg);
		padding: var(--space-0_5) var(--space-2);
		border-radius: var(--radius-full);
	}

	.archived-badge {
		font-size: var(--font-size-xs);
		font-weight: var(--font-weight-medium);
		color: var(--color-text-tertiary);
		background: var(--color-surface-sunken);
		padding: var(--space-0_5) var(--space-2);
		border-radius: var(--radius-full);
	}

	.project-description {
		font-size: var(--font-size-sm);
		color: var(--color-text-secondary);
		line-height: var(--leading-relaxed);
		margin: 0;
	}

	.project-meta {
		flex-wrap: wrap;
		display: flex;
		gap: var(--space-4);
	}

	.meta-item {
		font-size: var(--font-size-xs);
		color: var(--color-text-tertiary);
	}

	@media (prefers-reduced-motion: reduce) {
		.breadcrumb-link {
			flex-shrink: 0;
			transition: none;
		}
	}
</style>
