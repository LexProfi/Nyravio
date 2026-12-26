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
	import type { ArtifactVersionSummary } from '#lib/artifact/types.ts';

	let {
		versions,
		currentVersion,
		selectedVersion,
		onselect,
		onclearselection,
		oncompare
	}: {
		versions: ArtifactVersionSummary[];
		currentVersion: number;
		selectedVersion: number | null;
		onselect: (version: number) => void;
		onclearselection: () => void;
		oncompare: (baseVersion: number, compareVersion: number) => void;
	} = $props();

	function formatDate(dateStr: string): string {
		try {
			const date = new Date(dateStr);
			return date.toLocaleDateString(undefined, {
				month: 'short',
				day: 'numeric',
				hour: '2-digit',
				minute: '2-digit'
			});
		} catch {
			return dateStr;
		}
	}
</script>

<div class="version-panel" role="region" aria-label="Version history">
	<div class="version-panel-header">
		<span class="panel-title">Version History</span>
		<span class="version-count" aria-live="polite" aria-atomic="true">{versions.length}</span>
	</div>

	{#if selectedVersion !== null && selectedVersion !== currentVersion}
		<button
			type="button"
			class="compare-btn"
			onclick={() => oncompare(selectedVersion!, currentVersion)}
			aria-label="Compare with current"
		>
			<svg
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
				<line x1="18" y1="20" x2="18" y2="10" />
				<line x1="12" y1="20" x2="12" y2="4" />
				<line x1="6" y1="20" x2="6" y2="14" />
			</svg>
			Compare with current
		</button>
	{/if}

	{#if selectedVersion !== null}
		<button type="button" class="restore-latest-btn" onclick={onclearselection}>
			<svg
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
				<polyline points="1 4 1 10 7 10" />
				<path d="M3.51 15a9 9 0 1 0 2.13-9.36L1 10" />
			</svg>
			Back to latest
		</button>
	{/if}

	<div class="version-list" role="group" aria-label="Versions">
		{#each versions as version (version.version)}
			{@const isActive =
				selectedVersion !== null
					? version.version === selectedVersion
					: version.version === currentVersion}
			{@const isCurrent = version.version === currentVersion}
			<button
				type="button"
				class="version-item"
				class:active={isActive}
				aria-current={isActive ? 'true' : undefined}
				onclick={() => {
					if (isCurrent) {
						onclearselection();
					} else {
						onselect(version.version);
					}
				}}
			>
				<div class="version-main">
					<span class="version-number">v{version.version}</span>
					{#if isCurrent}
						<span class="current-badge">Current</span>
					{/if}
				</div>
				<div class="version-meta">
					<span class="version-date">{formatDate(version.createdAt)}</span>
				</div>
				{#if version.title}
					<div class="version-title">{version.title}</div>
				{/if}
			</button>
		{/each}
	</div>

	{#if versions.length === 0}
		<div class="empty-versions">
			<span>No version history</span>
		</div>
	{/if}
</div>

<style>
	.version-panel {
		display: flex;
		flex-direction: column;
		border-left: 1px solid var(--color-border-subtle);
		background: var(--color-surface);
		width: 220px;
		min-width: 220px;
		overflow: hidden;
	}

	.version-panel-header {
		display: flex;
		align-items: center;
		justify-content: space-between;
		padding: var(--space-2) var(--space-3);
		border-bottom: 1px solid var(--color-border-subtle);
		flex-shrink: 0;
	}

	.panel-title {
		font-size: var(--font-size-xs);
		font-weight: var(--font-weight-semibold);
		color: var(--color-text-secondary);
		text-transform: uppercase;
		letter-spacing: 0.04em;
	}

	.version-count {
		font-size: var(--font-size-xs);
		color: var(--color-text-tertiary);
		background: var(--color-surface-sunken);
		padding: 0 var(--space-1_5);
		border-radius: var(--radius-full);
		line-height: 1.6;
	}

	.compare-btn {
		display: flex;
		align-items: center;
		gap: var(--space-1_5);
		padding: var(--space-1_5) var(--space-3);
		border: none;
		border-bottom: 1px solid var(--color-border-subtle);
		background: var(--color-feedback-success-bg);
		color: var(--color-feedback-success-fg);
		font-size: var(--font-size-xs);
		font-family: var(--font-sans);
		cursor: pointer;
		flex-shrink: 0;
		transition: background-color var(--duration-fast) var(--ease-out);
	}

	.compare-btn:hover {
		background: var(--color-state-hover-bg);
	}

	.compare-btn:focus-visible {
		outline: 2px solid var(--color-border-focus);
		outline-offset: -2px;
	}

	.restore-latest-btn {
		display: flex;
		align-items: center;
		gap: var(--space-1_5);
		padding: var(--space-1_5) var(--space-3);
		border: none;
		border-bottom: 1px solid var(--color-border-subtle);
		background: var(--color-accent-subtle-bg);
		color: var(--color-accent-base);
		font-size: var(--font-size-xs);
		font-family: var(--font-sans);
		cursor: pointer;
		flex-shrink: 0;
		transition: background-color var(--duration-fast) var(--ease-out);
	}

	.restore-latest-btn:hover {
		background: var(--color-state-hover-bg);
	}

	.restore-latest-btn:focus-visible {
		outline: 2px solid var(--color-border-focus);
		outline-offset: -2px;
	}

	.version-list {
		flex: 1;
		overflow-y: auto;
		padding: var(--space-1) 0;
	}

	.version-item {
		display: flex;
		flex-direction: column;
		gap: var(--space-0_5);
		width: 100%;
		padding: var(--space-2) var(--space-3);
		border: none;
		background: none;
		cursor: pointer;
		text-align: left;
		font-family: var(--font-sans);
		transition:
			background-color var(--duration-fast) var(--ease-out),
			border-left-color var(--duration-fast) var(--ease-out);
		border-left: 2px solid transparent;
	}

	.version-item:hover {
		background: var(--color-state-hover-bg);
	}

	.version-item.active {
		background: var(--color-accent-subtle-bg);
		border-left-color: var(--color-accent-base);
	}

	.version-item:focus-visible {
		outline: 2px solid var(--color-border-focus);
		outline-offset: -2px;
	}

	.version-main {
		display: flex;
		align-items: center;
		gap: var(--space-1_5);
	}

	.version-number {
		font-size: var(--font-size-sm);
		font-weight: var(--font-weight-medium);
		color: var(--color-text-primary);
	}

	.current-badge {
		font-size: var(--font-size-xs);
		color: var(--color-accent-base);
		background: var(--color-accent-subtle-bg);
		padding: 0 var(--space-1);
		border-radius: var(--radius-sm);
		border: 1px solid var(--color-accent-subtle-border);
		line-height: 1.5;
	}

	.version-meta {
		display: flex;
		align-items: center;
		gap: var(--space-1);
	}

	.version-date {
		font-size: var(--font-size-xs);
		color: var(--color-text-tertiary);
	}

	.version-title {
		font-size: var(--font-size-xs);
		color: var(--color-text-secondary);
		overflow: hidden;
		text-overflow: ellipsis;
		white-space: nowrap;
	}

	.empty-versions {
		flex: 1;
		display: flex;
		align-items: center;
		justify-content: center;
		color: var(--color-text-tertiary);
		font-size: var(--font-size-xs);
		padding: var(--space-4);
	}
	@container canvas (max-width:40rem) {
		.version-panel {
			width: 100%;
			min-width: 0;
			border-left: none;
			border-top: 1px solid var(--color-border-subtle);
			max-height: 45%;
			overflow-y: auto;
		}
		.version-list {
			flex: 0 0 auto;
			display: flex;
			overflow-x: auto;
			overscroll-behavior-inline: contain;
		}
		.version-item {
			flex: 0 0 auto;
			width: min(12rem, 80%);
		}
	}
</style>
