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

	let {
		open,
		query,
		currentIndex,
		totalMatches,
		onquery,
		onclose,
		onnext,
		onprev
	}: {
		open: boolean;
		query: string;
		currentIndex: number;
		totalMatches: number;
		onquery: (q: string) => void;
		onclose: () => void;
		onnext: () => void;
		onprev: () => void;
	} = $props();

	let inputRef: HTMLInputElement | undefined = $state(undefined);

	const counterText = $derived(
		totalMatches > 0
			? `${currentIndex + 1} / ${totalMatches}`
			: query.length >= 2
				? '0 results'
				: ''
	);

	$effect(() => {
		if (!open) return;
		let cancelled = false;
		tick().then(() => {
			if (!cancelled) inputRef?.focus();
		});
		return () => {
			cancelled = true;
		};
	});

	function handleKeydown(e: KeyboardEvent) {
		if (e.key === 'Escape') {
			e.preventDefault();
			e.stopPropagation();
			onclose();
			return;
		}
		if (e.key === 'Enter' && e.shiftKey) {
			e.preventDefault();
			onprev();
			return;
		}
		if (e.key === 'Enter') {
			e.preventDefault();
			onnext();
			return;
		}
	}

	function handleInput(e: Event) {
		const target = e.target as HTMLInputElement;
		onquery(target.value);
	}
</script>

{#if open}
	<div class="chat-search-bar" role="search" aria-label="Find in conversation">
		<div class="search-icon" aria-hidden="true">
			<svg
				width="16"
				height="16"
				viewBox="0 0 24 24"
				fill="none"
				stroke="currentColor"
				stroke-width="2"
			>
				<circle cx="11" cy="11" r="8" />
				<line x1="21" y1="21" x2="16.65" y2="16.65" />
			</svg>
		</div>
		<input
			bind:this={inputRef}
			type="search"
			class="search-input"
			value={query}
			oninput={handleInput}
			onkeydown={handleKeydown}
			placeholder="Find in conversation…"
			aria-label="Search text"
			spellcheck="false"
			autocomplete="off"
		/>
		<span class="match-counter" aria-live="polite" aria-atomic="true">{counterText}</span>
		<div class="search-nav">
			<button
				type="button"
				class="nav-btn"
				onclick={onprev}
				disabled={totalMatches === 0}
				aria-label="Previous match"
			>
				<svg
					width="14"
					height="14"
					viewBox="0 0 24 24"
					fill="none"
					stroke="currentColor"
					stroke-width="2"
					aria-hidden="true"
				>
					<polyline points="18 15 12 9 6 15" />
				</svg>
			</button>
			<button
				type="button"
				class="nav-btn"
				onclick={onnext}
				disabled={totalMatches === 0}
				aria-label="Next match"
			>
				<svg
					width="14"
					height="14"
					viewBox="0 0 24 24"
					fill="none"
					stroke="currentColor"
					stroke-width="2"
					aria-hidden="true"
				>
					<polyline points="6 9 12 15 18 9" />
				</svg>
			</button>
		</div>
		<button type="button" class="close-btn" onclick={onclose} aria-label="Close search">
			<svg
				width="16"
				height="16"
				viewBox="0 0 24 24"
				fill="none"
				stroke="currentColor"
				stroke-width="2"
				aria-hidden="true"
			>
				<line x1="18" y1="6" x2="6" y2="18" />
				<line x1="6" y1="6" x2="18" y2="18" />
			</svg>
		</button>
	</div>
{/if}

<style>
	.chat-search-bar {
		display: flex;
		align-items: center;
		gap: var(--space-2);
		padding: var(--space-2) var(--space-3);
		background: var(--color-surface-elevated);
		border-bottom: 1px solid var(--color-border-subtle);
		min-height: var(--space-10);
	}

	.search-icon {
		flex-shrink: 0;
		color: var(--color-text-tertiary);
		display: flex;
		align-items: center;
	}

	.search-input {
		flex: 1;
		min-width: 0;
		border: none;
		background: transparent;
		font-size: var(--font-size-sm);
		color: var(--color-text-primary);
		outline: none;
		font-family: inherit;
	}

	.search-input::placeholder {
		color: var(--color-text-disabled);
	}

	.search-input::-webkit-search-cancel-button,
	.search-input::-webkit-search-decoration {
		display: none;
	}

	.match-counter {
		flex-shrink: 0;
		font-size: var(--font-size-xs);
		color: var(--color-text-tertiary);
		white-space: nowrap;
		min-width: 60px;
		text-align: center;
	}

	.search-nav {
		display: flex;
		gap: var(--space-0_5);
		flex-shrink: 0;
	}

	.nav-btn {
		display: flex;
		align-items: center;
		justify-content: center;
		width: var(--space-8);
		height: var(--space-8);
		border: none;
		background: transparent;
		color: var(--color-text-secondary);
		cursor: pointer;
		border-radius: var(--radius-sm);
		transition:
			color var(--duration-fast) var(--ease-out),
			background-color var(--duration-fast) var(--ease-out);
	}

	.nav-btn:hover:not(:disabled) {
		color: var(--color-text-primary);
		background: var(--color-state-hover-bg);
	}

	.nav-btn:focus-visible {
		outline: 2px solid var(--color-border-focus);
		outline-offset: -2px;
	}

	.nav-btn:disabled {
		opacity: var(--opacity-disabled, 0.4);
		cursor: default;
	}

	.close-btn {
		display: flex;
		align-items: center;
		justify-content: center;
		width: var(--space-8);
		height: var(--space-8);
		border: none;
		background: transparent;
		color: var(--color-text-tertiary);
		cursor: pointer;
		border-radius: var(--radius-sm);
		transition:
			color var(--duration-fast) var(--ease-out),
			background-color var(--duration-fast) var(--ease-out);
	}

	.close-btn:hover {
		color: var(--color-text-primary);
		background: var(--color-state-hover-bg);
	}

	.close-btn:focus-visible {
		outline: 2px solid var(--color-border-focus);
		outline-offset: -2px;
	}

	@media (prefers-reduced-motion: reduce) {
		.nav-btn,
		.close-btn {
			transition: none;
		}
	}
</style>
