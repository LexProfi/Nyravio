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
	import { computeDiff } from '#lib/artifact/diff.ts';
	import type { DiffViewStyle, DiffHunk, DiffLine } from '#lib/artifact/diff.ts';

	let {
		oldContent,
		newContent,
		oldVersion,
		newVersion,
		viewStyle,
		onchangestyle,
		onclose
	}: {
		oldContent: string | null;
		newContent: string | null;
		oldVersion: number;
		newVersion: number;
		viewStyle: DiffViewStyle;
		onchangestyle: (style: DiffViewStyle) => void;
		onclose: () => void;
	} = $props();

	const isLoading = $derived(oldContent === null || newContent === null);

	const diffResult = $derived.by(() => {
		if (oldContent === null || newContent === null) return null;
		return computeDiff(oldContent, newContent);
	});

	const isEmpty = $derived(diffResult !== null && diffResult.hunks.length === 0);

	const isInline = $derived(viewStyle === 'inline');

	// Synchronized scroll for side-by-side mode
	let leftPanel: HTMLDivElement | undefined = $state(undefined);
	let rightPanel: HTMLDivElement | undefined = $state(undefined);
	let scrolling = false;

	function syncScroll(source: HTMLDivElement, target: HTMLDivElement | undefined) {
		if (scrolling || !target) return;
		scrolling = true;
		requestAnimationFrame(() => {
			if (target) {
				target.scrollTop = source.scrollTop;
				target.scrollLeft = source.scrollLeft;
			}
			scrolling = false;
		});
	}

	function hunkCollapsedCount(hunk: DiffHunk, prevHunk: DiffHunk | null): number {
		if (!prevHunk) {
			// Lines before the first hunk
			return hunk.oldStart > 1 ? hunk.oldStart - 1 : 0;
		}
		const prevEnd = prevHunk.oldStart + prevHunk.oldCount;
		return hunk.oldStart > prevEnd ? hunk.oldStart - prevEnd : 0;
	}

	// Side-by-side: split hunk lines into left/right paired arrays
	function splitHunkLines(
		lines: DiffLine[]
	): Array<{ left: DiffLine | null; right: DiffLine | null }> {
		const pairs: Array<{ left: DiffLine | null; right: DiffLine | null }> = [];
		let i = 0;
		while (i < lines.length) {
			const line = lines[i];
			if (line.kind === 'equal') {
				pairs.push({ left: line, right: line });
				i++;
			} else if (line.kind === 'delete') {
				// Collect consecutive deletes, then pair with consecutive adds
				const deletes: DiffLine[] = [];
				while (i < lines.length && lines[i].kind === 'delete') {
					deletes.push(lines[i]);
					i++;
				}
				const adds: DiffLine[] = [];
				while (i < lines.length && lines[i].kind === 'add') {
					adds.push(lines[i]);
					i++;
				}
				const maxLen = Math.max(deletes.length, adds.length);
				for (let j = 0; j < maxLen; j++) {
					pairs.push({
						left: j < deletes.length ? deletes[j] : null,
						right: j < adds.length ? adds[j] : null
					});
				}
			} else {
				// Standalone add (no preceding delete)
				pairs.push({ left: null, right: line });
				i++;
			}
		}
		return pairs;
	}
</script>

<div class="diff-viewer" role="region" aria-label="Version diff">
	<!-- Header -->
	<div class="diff-header">
		<div class="diff-label">
			<span class="version-label">v{oldVersion}</span>
			<span class="arrow" aria-hidden="true">&rarr;</span>
			<span class="version-label">v{newVersion}</span>
		</div>

		{#if diffResult}
			<div class="diff-stats">
				{#if diffResult.summary.additions > 0}
					<span class="stat-chip stat-add">+{diffResult.summary.additions}</span>
				{/if}
				{#if diffResult.summary.deletions > 0}
					<span class="stat-chip stat-delete">&minus;{diffResult.summary.deletions}</span>
				{/if}
				{#if diffResult.summary.additions === 0 && diffResult.summary.deletions === 0}
					<span class="stat-chip stat-equal">No changes</span>
				{/if}
			</div>
		{/if}

		<div class="diff-controls">
			<button
				type="button"
				class="mode-btn"
				aria-pressed={!isInline}
				class:active={!isInline}
				onclick={() => onchangestyle('side-by-side')}
				aria-label="Side-by-side view"
				title="Side-by-side"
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
					<rect x="3" y="3" width="18" height="18" rx="2" />
					<line x1="12" y1="3" x2="12" y2="21" />
				</svg>
			</button>
			<button
				type="button"
				class="mode-btn"
				aria-pressed={isInline}
				class:active={isInline}
				onclick={() => onchangestyle('inline')}
				aria-label="Inline view"
				title="Inline"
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
					<rect x="3" y="3" width="18" height="18" rx="2" />
					<line x1="3" y1="9" x2="21" y2="9" />
					<line x1="3" y1="15" x2="21" y2="15" />
				</svg>
			</button>
			<button
				type="button"
				class="close-btn"
				onclick={onclose}
				aria-label="Close diff view"
				title="Close"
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
					<line x1="18" y1="6" x2="6" y2="18" />
					<line x1="6" y1="6" x2="18" y2="18" />
				</svg>
			</button>
		</div>
	</div>

	<!-- Content -->
	<div class="diff-body">
		{#if isLoading}
			<div class="diff-loading" aria-label="Loading diff" aria-busy="true">
				<div class="shimmer-line" style="width: 80%"></div>
				<div class="shimmer-line" style="width: 60%"></div>
				<div class="shimmer-line" style="width: 70%"></div>
			</div>
		{:else if isEmpty}
			<div class="diff-empty">
				<span>No changes between versions</span>
			</div>
		{:else if diffResult && isInline}
			<!-- Inline mode -->
			<div class="inline-diff">
				{#each diffResult.hunks as hunk, hunkIdx (hunkIdx)}
					{@const collapsed = hunkCollapsedCount(
						hunk,
						hunkIdx > 0 ? diffResult.hunks[hunkIdx - 1] : null
					)}
					{#if collapsed > 0}
						<div class="collapsed-separator">
							<span>... {collapsed} unchanged {collapsed === 1 ? 'line' : 'lines'} ...</span>
						</div>
					{/if}
					{#each hunk.lines as line, lineIdx (lineIdx)}
						<div
							class="diff-line"
							class:line-add={line.kind === 'add'}
							class:line-delete={line.kind === 'delete'}
							class:line-equal={line.kind === 'equal'}
						>
							<span class="line-num old-num"
								>{line.oldLineNumber !== null ? line.oldLineNumber : ''}</span
							>
							<span class="line-num new-num"
								>{line.newLineNumber !== null ? line.newLineNumber : ''}</span
							>
							<span class="line-marker"
								>{line.kind === 'add' ? '+' : line.kind === 'delete' ? '-' : ' '}</span
							>
							<span class="line-content">{line.content}</span>
						</div>
					{/each}
				{/each}
			</div>
		{:else if diffResult}
			<!-- Side-by-side mode -->
			<div class="side-by-side-diff">
				<div
					class="side-panel left-panel"
					bind:this={leftPanel}
					onscroll={() => leftPanel && syncScroll(leftPanel, rightPanel)}
				>
					{#each diffResult.hunks as hunk, hunkIdx (hunkIdx)}
						{@const collapsed = hunkCollapsedCount(
							hunk,
							hunkIdx > 0 ? diffResult.hunks[hunkIdx - 1] : null
						)}
						{@const pairs = splitHunkLines(hunk.lines)}
						{#if collapsed > 0}
							<div class="collapsed-separator">
								<span>... {collapsed} unchanged ...</span>
							</div>
						{/if}
						{#each pairs as pair, pairIdx (pairIdx)}
							<div
								class="diff-line"
								class:line-delete={pair.left !== null && pair.left.kind === 'delete'}
								class:line-equal={pair.left !== null && pair.left.kind === 'equal'}
								class:line-empty={pair.left === null}
							>
								<span class="line-num"
									>{pair.left?.oldLineNumber !== null && pair.left?.oldLineNumber !== undefined
										? pair.left.oldLineNumber
										: ''}</span
								>
								<span class="line-content">{pair.left !== null ? pair.left.content : ''}</span>
							</div>
						{/each}
					{/each}
				</div>
				<div
					class="side-panel right-panel"
					bind:this={rightPanel}
					onscroll={() => rightPanel && syncScroll(rightPanel, leftPanel)}
				>
					{#each diffResult.hunks as hunk, hunkIdx (hunkIdx)}
						{@const collapsed = hunkCollapsedCount(
							hunk,
							hunkIdx > 0 ? diffResult.hunks[hunkIdx - 1] : null
						)}
						{@const pairs = splitHunkLines(hunk.lines)}
						{#if collapsed > 0}
							<div class="collapsed-separator">
								<span>... {collapsed} unchanged ...</span>
							</div>
						{/if}
						{#each pairs as pair, pairIdx (pairIdx)}
							<div
								class="diff-line"
								class:line-add={pair.right !== null && pair.right.kind === 'add'}
								class:line-equal={pair.right !== null && pair.right.kind === 'equal'}
								class:line-empty={pair.right === null}
							>
								<span class="line-num"
									>{pair.right?.newLineNumber !== null && pair.right?.newLineNumber !== undefined
										? pair.right.newLineNumber
										: ''}</span
								>
								<span class="line-content">{pair.right !== null ? pair.right.content : ''}</span>
							</div>
						{/each}
					{/each}
				</div>
			</div>
		{/if}
	</div>
</div>

<style>
	.diff-viewer {
		display: flex;
		flex-direction: column;
		height: 100%;
		overflow: hidden;
	}

	.diff-header {
		display: flex;
		align-items: center;
		justify-content: space-between;
		padding: var(--space-2) var(--space-3);
		border-bottom: 1px solid var(--color-border-subtle);
		background: var(--color-surface-sunken);
		flex-shrink: 0;
		gap: var(--space-2);
	}

	.diff-label {
		display: flex;
		align-items: center;
		gap: var(--space-1_5);
	}

	.version-label {
		font-size: var(--font-size-sm);
		font-weight: var(--font-weight-semibold);
		color: var(--color-text-primary);
		font-family: var(--font-mono);
	}

	.arrow {
		color: var(--color-text-tertiary);
		font-size: var(--font-size-sm);
	}

	.diff-stats {
		display: flex;
		align-items: center;
		gap: var(--space-1_5);
	}

	.stat-chip {
		font-size: var(--font-size-xs);
		font-weight: var(--font-weight-semibold);
		padding: 0 var(--space-1_5);
		border-radius: var(--radius-full);
		line-height: 1.6;
		font-family: var(--font-mono);
	}

	.stat-add {
		color: var(--color-feedback-success-fg);
		background: var(--color-feedback-success-bg);
	}

	.stat-delete {
		color: var(--color-feedback-error-fg);
		background: var(--color-feedback-error-bg);
	}

	.stat-equal {
		color: var(--color-text-tertiary);
		background: var(--color-surface-sunken);
	}

	.diff-controls {
		display: flex;
		align-items: center;
		gap: var(--space-1);
	}

	.mode-btn,
	.close-btn {
		display: flex;
		align-items: center;
		justify-content: center;
		width: 28px;
		height: 28px;
		border: 1px solid var(--color-border-subtle);
		background: var(--color-surface);
		color: var(--color-text-secondary);
		cursor: pointer;
		border-radius: var(--radius-sm);
		transition:
			background-color var(--duration-fast) var(--ease-out),
			color var(--duration-fast) var(--ease-out),
			border-color var(--duration-fast) var(--ease-out);
	}

	.mode-btn:hover,
	.close-btn:hover {
		background: var(--color-state-hover-bg);
		color: var(--color-text-primary);
	}

	.mode-btn.active {
		background: var(--color-accent-subtle-bg);
		color: var(--color-accent-base);
		border-color: var(--color-accent-subtle-border);
	}

	.mode-btn:focus-visible,
	.close-btn:focus-visible {
		outline: 2px solid var(--color-border-focus);
		outline-offset: -2px;
	}

	/* Body */
	.diff-body {
		flex: 1;
		overflow: hidden;
		display: flex;
	}

	.diff-loading {
		display: flex;
		flex-direction: column;
		padding: var(--space-4);
		gap: var(--space-3);
		width: 100%;
	}

	.shimmer-line {
		height: var(--space-4);
		background: linear-gradient(
			90deg,
			var(--color-surface-sunken) 25%,
			var(--color-surface-elevated) 50%,
			var(--color-surface-sunken) 75%
		);
		background-size: 200% 100%;
		animation: shimmer 1.5s ease-in-out infinite;
		border-radius: var(--radius-sm);
	}

	@keyframes shimmer {
		0% {
			background-position: 200% 0;
		}
		100% {
			background-position: -200% 0;
		}
	}

	.diff-empty {
		flex: 1;
		display: flex;
		align-items: center;
		justify-content: center;
		color: var(--color-text-tertiary);
		font-size: var(--font-size-sm);
	}

	/* Inline mode */
	.inline-diff {
		flex: 1;
		overflow: auto;
		font-family: var(--font-mono);
		font-size: var(--font-size-xs);
		line-height: 1.6;
	}

	.inline-diff .diff-line {
		display: flex;
		white-space: pre;
	}

	.inline-diff .line-num {
		flex-shrink: 0;
		width: 3.5em;
		text-align: right;
		padding-right: var(--space-1);
		color: var(--color-text-tertiary);
		user-select: none;
	}

	.inline-diff .line-marker {
		flex-shrink: 0;
		width: 1.5em;
		text-align: center;
		color: var(--color-text-tertiary);
		user-select: none;
	}

	.inline-diff .line-content {
		white-space: pre-wrap;
		overflow-wrap: anywhere;
		min-width: 0;
		flex: 1;
		padding-right: var(--space-2);
	}

	.inline-diff .line-add {
		background: var(--color-feedback-success-bg);
	}

	.inline-diff .line-add .line-marker {
		color: var(--color-feedback-success-fg);
	}

	.inline-diff .line-delete {
		background: var(--color-feedback-error-bg);
	}

	.inline-diff .line-delete .line-marker {
		color: var(--color-feedback-error-fg);
	}

	/* Collapsed separator */
	.collapsed-separator {
		display: flex;
		align-items: center;
		justify-content: center;
		padding: var(--space-1) 0;
		background: var(--color-surface-sunken);
		border-top: 1px solid var(--color-border-subtle);
		border-bottom: 1px solid var(--color-border-subtle);
	}

	.collapsed-separator span {
		font-size: var(--font-size-xs);
		color: var(--color-text-tertiary);
		font-family: var(--font-mono);
	}

	/* Side-by-side mode */
	.side-by-side-diff {
		display: grid;
		grid-template-columns: 1fr 1fr;
		flex: 1;
		overflow: hidden;
	}

	.side-panel {
		overflow: auto;
		font-family: var(--font-mono);
		font-size: var(--font-size-xs);
		line-height: 1.6;
	}

	.left-panel {
		border-right: 1px solid var(--color-border-subtle);
	}

	.side-panel .diff-line {
		display: flex;
		white-space: pre;
	}

	.side-panel .line-num {
		flex-shrink: 0;
		width: 3.5em;
		text-align: right;
		padding-right: var(--space-1);
		color: var(--color-text-tertiary);
		user-select: none;
	}

	.side-panel .line-content {
		flex: 1;
		padding-right: var(--space-2);
	}

	.side-panel .line-add {
		background: var(--color-feedback-success-bg);
	}

	.side-panel .line-delete {
		background: var(--color-feedback-error-bg);
	}

	.side-panel .line-empty {
		background: var(--color-surface-sunken);
	}

	.side-panel .line-empty .line-content::after {
		content: '\00a0';
	}
</style>
