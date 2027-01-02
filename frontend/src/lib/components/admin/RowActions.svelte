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
	import { tick, onDestroy, type Snippet } from 'svelte';
	let { edit, children }: { edit: () => void; children: Snippet } = $props();
	let panel: HTMLDivElement, trigger: HTMLButtonElement, tip: HTMLSpanElement;
	let open = $state(false);
	let tooltip = $state('');
	function place(box: HTMLElement, anchor: HTMLElement) {
		const rect = anchor.getBoundingClientRect();
		const x = Math.max(6, Math.min(innerWidth - box.offsetWidth - 6, rect.right - box.offsetWidth));
		const y =
			rect.bottom + box.offsetHeight + 10 > innerHeight
				? rect.top - box.offsetHeight - 4
				: rect.bottom + 4;
		box.style.left = x + 'px';
		box.style.top = Math.max(6, Math.min(innerHeight - box.offsetHeight - 6, y)) + 'px';
	}
	let hintRevision = 0;
	async function hint(e: Event) {
		if (open || !tip.showPopover) return;
		const button = e.currentTarget as HTMLButtonElement;
		const revision = ++hintRevision;
		tooltip = button.getAttribute('aria-label') ?? '';
		// Modal teardown can restore focus during a pending catalogue update.
		await tick();
		if (revision !== hintRevision || open || !button.isConnected) return;
		tip.showPopover();
		place(tip, button);
	}
	function hide() {
		hintRevision++;
		tip?.hidePopover?.();
	}
	function buttons() {
		return Array.from(panel.querySelectorAll<HTMLButtonElement>('button:not(:disabled)'));
	}
	function close() {
		if (open) {
			panel.hidePopover();
			open = false;
			trigger.focus({ preventScroll: true });
		}
	}
	function toggle() {
		if (open) return close();
		hide();
		panel.showPopover();
		open = true;
		place(panel, trigger);
		buttons()[0]?.focus({ preventScroll: true });
	}
	function key(e: KeyboardEvent) {
		if (e.key === 'Escape' || e.key === 'Tab') {
			if (e.key === 'Escape') e.preventDefault();
			e.stopPropagation();
			close();
			return;
		}
		const list = buttons(),
			index = list.indexOf(document.activeElement as HTMLButtonElement);
		const next = (
			{ ArrowDown: index + 1, ArrowUp: index - 1, Home: 0, End: list.length - 1 } as Record<
				string,
				number
			>
		)[e.key];
		if (next !== undefined) {
			e.preventDefault();
			list[(next + list.length) % list.length]?.focus();
		}
	}
	function listen(node: HTMLDivElement) {
		const sync = () => {
			open = node.matches(':popover-open');
		};
		const pick = (e: MouseEvent) => {
			if ((e.target as Element).closest('button')) close();
		};
		node.addEventListener('toggle', sync);
		node.addEventListener('keydown', key);
		node.addEventListener('click', pick, true);
		return {
			destroy() {
				node.removeEventListener('toggle', sync);
				node.removeEventListener('keydown', key);
				node.removeEventListener('click', pick, true);
			}
		};
	}
	$effect(() => {
		if (!open) return;
		function update() {
			if (trigger.getClientRects().length) place(panel, trigger);
			else panel.hidePopover();
		}
		window.addEventListener('resize', update);
		document.addEventListener('scroll', update, true);
		return () => {
			window.removeEventListener('resize', update);
			document.removeEventListener('scroll', update, true);
		};
	});
	onDestroy(hide);
</script>

<div class="controls">
	<button
		type="button"
		aria-label="Edit"
		onmouseenter={hint}
		onmouseleave={hide}
		onfocus={hint}
		onblur={hide}
		onclick={() => {
			hide();
			edit();
		}}
	>
		<span class="sr-only">Edit</span>
		<svg viewBox="0 0 24 24" aria-hidden="true"
			><path d="m15 5 4 4M4 20l5-1L21 7a2.8 2.8 0 0 0-4-4L5 15Z" /></svg
		></button
	>
	<button
		type="button"
		aria-label="More actions"
		aria-expanded={open}
		bind:this={trigger}
		onmouseenter={hint}
		onmouseleave={hide}
		onfocus={hint}
		onblur={hide}
		onclick={toggle}
	>
		<svg viewBox="0 0 24 24" aria-hidden="true"
			>{#each [5, 12, 19] as x (x)}<circle cx={x} cy="12" r="1" fill="currentColor" />{/each}</svg
		></button
	>
	<span popover="manual" role="tooltip" bind:this={tip}>{tooltip}</span>
	<div popover="auto" role="group" aria-label="More actions" bind:this={panel} use:listen>
		{@render children()}
	</div>
</div>

<style>
	.sr-only {
		position: absolute;
		width: 1px;
		height: 1px;
		clip-path: inset(50%);
	}
	.controls {
		position: relative;
		display: inline-flex;
		align-items: center;
		gap: var(--space-1);
	}
	.controls > button {
		display: grid;
		place-items: center;
		background: transparent;
		border: 0;
		color: var(--color-text-secondary);
		padding: 0;
		cursor: pointer;
		width: 2rem;
		height: 2rem;
		border-radius: var(--radius-md);
	}
	svg {
		width: 1rem;
		height: 1rem;
		fill: none;
		stroke: currentColor;
		stroke-width: 2;
		stroke-linejoin: round;
	}
	[popover] {
		position: fixed;
		inset: auto;
		box-shadow: var(--shadow-md);
		overscroll-behavior: contain;
		margin: 0;
		padding: var(--space-1);
		border: 1px solid var(--color-border);
		border-radius: var(--radius-md);
		background: var(--color-surface-elevated);
		color: var(--color-text-primary);
		max-height: calc(100dvh - 1rem);
		max-width: calc(100vw - 1rem);
		font-size: var(--font-size-xs);
	}
	[role='tooltip'] {
		pointer-events: none;
		padding: var(--space-1) var(--space-2);
	}
	.controls [popover] :global(button) {
		display: block;
		text-align: left;
		width: 100%;
		min-width: min(11rem, 70vw);
		min-height: 2.25rem;
		cursor: pointer;
		padding: var(--space-2) var(--space-3);
		border-radius: var(--radius-sm);
		color: inherit;
		font-size: var(--font-size-sm);
		text-decoration: none;
	}
	.controls [popover] :global(button.destructive) {
		border-top: 1px solid var(--color-border-subtle);
		margin-top: var(--space-1);
		color: var(--color-feedback-error-fg);
	}
	.controls :global(button:disabled) {
		opacity: 0.55;
		cursor: not-allowed;
	}
	.controls :global(button:enabled:hover),
	.controls > button[aria-expanded='true'] {
		background: var(--color-state-hover-bg);
	}
	.controls :global(button:focus-visible) {
		outline: 2px solid var(--color-border-focus);
	}
	@media (pointer: coarse) {
		.controls > button {
			height: 2.75rem;
			width: 2.75rem;
		}
		.controls [popover] :global(button) {
			min-height: 2.75rem;
		}
	}
</style>
