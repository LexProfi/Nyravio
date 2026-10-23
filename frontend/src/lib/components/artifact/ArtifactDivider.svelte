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
	let {
		ratio,
		onratiochange
	}: { ratio: number; onratiochange: (r: number) => void } = $props();

	let dragging = $state(false);
	let containerWidth = 0;

	function snap(r: number): number {
		const snaps = [0.3, 0.4, 0.5, 0.6, 0.7];
		for (const s of snaps) {
			if (Math.abs(r - s) < 0.02) return s;
		}
		return r;
	}

	function handlePointerDown(e: PointerEvent) {
		dragging = true;
		const target = e.currentTarget as HTMLElement;
		target.setPointerCapture(e.pointerId);
		containerWidth = target.parentElement?.clientWidth ?? 0;
	}

	function handlePointerMove(e: PointerEvent) {
		if (!dragging || !containerWidth) return;
		const target = e.currentTarget as HTMLElement;
		const parentRect = target.parentElement?.getBoundingClientRect();
		if (!parentRect) return;
		const x = e.clientX - parentRect.left;
		let newRatio = x / parentRect.width;
		newRatio = snap(Math.max(0.25, Math.min(0.8, newRatio)));
		onratiochange(newRatio);
	}

	function handlePointerUp(e: PointerEvent) {
		dragging = false;
		const target = e.currentTarget as HTMLElement;
		target.releasePointerCapture(e.pointerId);
	}

	function handleKeyDown(e: KeyboardEvent) {
		if (e.key === 'ArrowLeft') {
			e.preventDefault();
			onratiochange(snap(Math.max(0.25, ratio - 0.05)));
		} else if (e.key === 'ArrowRight') {
			e.preventDefault();
			onratiochange(snap(Math.min(0.8, ratio + 0.05)));
		}
	}

	const chatPercent = $derived(Math.round(ratio * 100));
	const canvasPercent = $derived(100 - chatPercent);
</script>

<!-- svelte-ignore a11y_no_noninteractive_element_interactions -->
<!-- svelte-ignore a11y_no_noninteractive_tabindex -->
<div
	class="divider"
	class:dragging
	role="separator"
	aria-orientation="vertical"
	aria-valuenow={Math.round(ratio * 100)}
	aria-valuemin={25}
	aria-valuemax={80}
	aria-label="Resize chat and canvas panels"
	aria-valuetext="Chat {chatPercent}%, Canvas {canvasPercent}%"
	tabindex="0"
	onpointerdown={handlePointerDown}
	onpointermove={handlePointerMove}
	onpointerup={handlePointerUp}
	onkeydown={handleKeyDown}
>
	<div class="divider-line"></div>
</div>

<style>
	.divider {
		position: relative;
		width: 12px;
		cursor: col-resize;
		display: flex;
		align-items: center;
		justify-content: center;
		flex-shrink: 0;
		z-index: 1;
		touch-action: none;
	}

	.divider-line {
		width: 2px;
		height: 100%;
		background: var(--color-border-subtle);
		border-radius: var(--radius-full);
		transition:
			width var(--duration-fast) var(--ease-out),
			background-color var(--duration-fast) var(--ease-out);
	}

	.divider:hover .divider-line,
	.divider.dragging .divider-line {
		width: 4px;
		background: var(--color-accent-base);
	}

	.divider:focus-visible {
		outline: 2px solid var(--color-border-focus);
		outline-offset: -2px;
	}
</style>
