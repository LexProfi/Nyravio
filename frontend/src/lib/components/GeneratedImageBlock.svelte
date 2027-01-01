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
	import { onMount, tick } from 'svelte';
	import { SvelteSet } from 'svelte/reactivity';
	import { modalOverlay } from './modal-focus.ts';
	import GenerationMask from './GenerationMask.svelte';
	import ConfirmDialog from './ConfirmDialog.svelte';
	import { api } from '#lib/api/client.ts';
	import { loadImage } from '#lib/imagegen/load.ts';
	import type { GeneratedImageInfo as Picture } from '#lib/imagegen/types.ts';

	let {
		images,
		onregenerate,
		oneditregenerate
	}: {
		images: Picture[];
		onregenerate?: (prompt: string) => void;
		oneditregenerate?: (prompt: string) => void;
	} = $props();
	type Details = {
		model?: string;
		image: { prompt?: string; revisedPrompt?: string; qualityTier?: string };
	};
	let urls = $state<Record<string, string>>({});
	let errors = $state<Record<string, string>>({});
	let removed = $state<Record<string, boolean>>({});
	let attempts = $state<Record<string, number>>({});
	let viewer = $state('');
	let closeButton = $state<HTMLButtonElement>();
	let menu = $state('');
	let info = $state<Details | null>(null);
	let lookupFailed = $state(false);
	let selected = $state<Picture | null>(null);
	let action = $state<'details' | 'delete' | 'generate' | null>(null);
	let busy = $state(false);
	let failed = $state(false);
	let channel: BroadcastChannel | undefined;
	let anchor: HTMLButtonElement;
	let request: AbortController | undefined;
	const lifetime = new AbortController();
	const loadingDownloads = new SvelteSet<string>();
	const visible = $derived(images.filter((i) => !removed[i.imageId]));
	const ratios = $derived(
		visible.map((img) => 'minmax(8rem, ' + img.width / img.height + 'fr)').join(' ')
	);
	const ready = $derived(visible.filter((i) => urls[i.imageId]));
	const index = $derived(ready.findIndex((i) => i.imageId === viewer));
	const current = $derived(ready[index]);

	function dismiss() {
		request?.abort();
		menu = '';
		action = null;
		selected = null;
		info = null;
	}
	function forget(id: string) {
		if (viewer === id) show(ready[index + 1] ?? ready[index - 1]);
		if (selected?.imageId === id) dismiss();
		removed[id] = true;
	}
	onMount(() => {
		if (typeof BroadcastChannel !== 'undefined') {
			channel = new BroadcastChannel('generated-image-removals');
			channel.onmessage = (e) => {
				if (images.some((i) => i.imageId === e.data)) forget(e.data);
			};
		}
		return () => {
			lifetime.abort();
			channel?.close();
			request?.abort();
		};
	});
	// A keyed teardown can still see the previous viewer selection.
	// Reconcile against the committed gallery after a sibling is removed.
	$effect(() => {
		if (viewer && !visible.some((img) => img.imageId === viewer)) show(ready[0]);
		if (selected && !visible.some((img) => img.imageId === selected?.imageId)) dismiss();
	});
	function mount(node: HTMLElement, id: string) {
		let cancel: (() => void) | undefined;
		function start() {
			if (cancel) return;
			cancel = loadImage(
				id,
				(src) => (urls[id] = src),
				(status) => {
					if (status === 410) forget(id);
					else
						errors[id] =
							status === -1
								? 'Image could not be decoded.'
								: status === 403
									? 'Image access denied.'
									: status === 404
										? 'Image unavailable.'
										: 'Could not load image.';
				}
			);
		}
		const observer =
			typeof IntersectionObserver === 'undefined'
				? null
				: new IntersectionObserver(
						(entries) => {
							if (entries.some((e) => e.isIntersecting)) {
								observer?.disconnect();
								start();
							}
						},
						{ rootMargin: '600px' }
					);
		if (observer) observer.observe(node);
		else start();
		return {
			destroy() {
				observer?.disconnect();
				cancel?.();
				delete urls[id];
				delete errors[id];
			}
		};
	}
	async function download(img: Picture) {
		const id = img.imageId;
		if (loadingDownloads.has(id)) return;
		loadingDownloads.add(id);
		failed = false;
		try {
			// Recheck current project and source access before exporting the cached blob.
			await api.get('/api/images/' + encodeURIComponent(id) + '/details', false, lifetime.signal);
			if (!urls[id] || removed[id] || lifetime.signal.aborted) return;
			const link = document.createElement('a');
			link.href = urls[id];
			link.download = 'generated-image.' + (img.mimeType === 'image/jpeg' ? 'jpg' : 'png');
			link.click();
		} catch {
			if (!lifetime.signal.aborted) failed = true;
		} finally {
			loadingDownloads.delete(id);
		}
	}
	function closeMenu() {
		const target = anchor;
		dismiss();
		target?.focus({ preventScroll: true });
	}
	async function toggle(img: Picture, button: HTMLButtonElement) {
		if (menu === img.imageId) {
			closeMenu();
			return;
		}
		dismiss();
		anchor = button;
		selected = img;
		menu = img.imageId;
		lookupFailed = false;
		const controller = (request = new AbortController());
		try {
			const details = await api.get<Details>(
				'/api/images/' + encodeURIComponent(img.imageId) + '/details',
				false,
				controller.signal
			);
			if (!controller.signal.aborted) info = details;
		} catch {
			if (!controller.signal.aborted) lookupFailed = true;
		}
	}
	function choose(next: typeof action) {
		menu = '';
		anchor?.focus({ preventScroll: true });
		action = next;
	}
	async function confirm() {
		if (busy || !selected) return;
		const id = selected.imageId;
		busy = true;
		failed = false;
		try {
			if (action === 'delete') {
				await api.delete('/api/images/' + encodeURIComponent(id));
				channel?.postMessage(id);
				forget(id);
				await tick();
				closeButton?.focus({ preventScroll: true });
			} else if (action === 'generate' && info?.image.prompt) {
				const prompt = info.image.prompt;
				show();
				await onregenerate?.(
					'Generate one image using this prompt exactly as visual content:\n' + prompt
				);
			}
		} catch {
			failed = true;
		} finally {
			busy = false;
			if (selected?.imageId === id) dismiss();
		}
	}
	function edit() {
		const prompt = info?.image.prompt;
		dismiss();
		viewer = '';
		if (prompt) oneditregenerate?.(prompt);
	}

	let zoom = $state(1),
		x = $state(0),
		y = $state(0);
	let drag: { x: number; y: number } | null = null;
	function scale(value: number) {
		zoom = Math.max(1, Math.min(8, value));
		x = y = 0;
		drag = null;
	}
	function show(img?: Picture) {
		dismiss();
		scale(1);
		viewer = img?.imageId ?? '';
	}
	function move(e: PointerEvent) {
		if (!drag) return;
		const el = e.currentTarget as HTMLElement;
		const limit = (size: number, value: number) =>
			Math.sign(value) * Math.min(Math.abs(value), (size * (zoom - 1)) / 2);
		const image = el.querySelector('img');
		if (!image) return;
		x = limit(image.clientWidth, e.clientX - drag.x);
		y = limit(image.clientHeight, e.clientY - drag.y);
	}
	function key(e: KeyboardEvent) {
		if (menu && e.key === 'Escape') {
			e.preventDefault();
			e.stopPropagation();
			closeMenu();
			return;
		}
		if (action || menu || !current) return;
		if (e.key === 'ArrowLeft' && index > 0) show(ready[index - 1]);
		if (e.key === 'ArrowRight' && index + 1 < ready.length) show(ready[index + 1]);
	}
	function viewerFocus(node: HTMLElement) {
		const original = document.body.style.overflow;
		document.body.style.overflow = 'hidden';
		const focus = modalOverlay(node, () => show());
		return {
			destroy() {
				document.body.style.overflow = original;
				focus.destroy();
			}
		};
	}
</script>

<svelte:window
	onpointerdown={(e) => {
		if (menu && !anchor?.parentElement?.contains(e.target as Node)) dismiss();
	}}
	onresize={() => scale(1)}
/>
{#snippet actions(img: Picture, full = false)}
	{@const id = img.imageId}
	<div
		class="actions"
		inert={!full && !!current}
		class:expanded={menu === id && full === !!current}
		onfocusout={(e) => {
			if (menu === id && e.relatedTarget && !e.currentTarget.contains(e.relatedTarget as Node))
				dismiss();
		}}
	>
		<button aria-label="Download" title="Download" onclick={() => download(img)}
			><svg viewBox="0 0 24 24"
				><path d="M21 15v4a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2v-4M12 3v12m-5-5 5 5 5-5" /></svg
			></button
		>
		{#if !full}<button aria-label="Open full size" title="Open full size" onclick={() => show(img)}
				><svg viewBox="0 0 24 24"><path d="M4 9V4h5m6 0h5v5M4 15v5h5m6 0h5v-5" /></svg></button
			>{/if}
		<button
			title="More actions"
			aria-label="More actions"
			aria-expanded={menu === id && full === !!current}
			onclick={(e) => toggle(img, e.currentTarget)}
			><svg viewBox="0 0 24 24"><path stroke-width="3" d="M5 12h.1M12 12h.1M19 12h.1" /></svg
			></button
		>
		{#if menu === id && full === !!current}
			<div class="popup">
				<button onclick={() => choose('details')}>Image details</button>
				{#if info?.image.prompt}
					{#if oneditregenerate}<button onclick={edit}>Edit prompt</button>{/if}
					{#if onregenerate}<button disabled={busy} onclick={() => choose('generate')}
							>Regenerate</button
						>{/if}
				{/if}
				<button class="danger" onclick={() => choose('delete')}>Delete image</button>
			</div>
		{/if}
	</div>
{/snippet}
<div
	class="generated-image-block"
	onkeydowncapture={key}
	role="group"
	aria-label="Generated images"
>
	{#if !images.length}
		<div class="image-placeholder loading"><GenerationMask label="Generating image" silent /></div>
	{:else if visible.length}
		<div
			class="image-gallery"
			style:--columns={ratios}
			class:pair={visible.length === 2}
			class:trio={visible.length === 3}
			class:multi={visible.length > 1}
			class:many={visible.length === 3 || visible.length > 4}
		>
			{#each visible as img, i (img.imageId)}
				{@const id = img.imageId}
				{#key attempts[id]}
					<div use:mount={id} class="tile" style:aspect-ratio={img.width + ' / ' + img.height}>
						{#if urls[id]}
							<button class="image-btn" aria-label="View full size" onclick={() => show(img)}
								><img
									class="gen-image"
									src={urls[id]}
									alt={'Generated image ' + (i + 1)}
									width={img.width}
									height={img.height}
								/></button
							>
							{@render actions(img)}
						{:else if errors[id]}
							<div class="problem">
								{errors[id]}<button onclick={() => (attempts[id] = (attempts[id] ?? 0) + 1)}
									>Retry download</button
								>
							</div>
						{:else}
							<div class="image-placeholder loading">
								<GenerationMask label="Loading image" silent />
							</div>
						{/if}
					</div>
				{/key}
			{/each}
		</div>
	{:else}<small>Images removed.</small>{/if}
	{#if failed}<small role="alert">Action failed. Please try again.</small>{/if}
	{#if current}
		<div class="overlay" role="dialog" aria-modal="true" aria-label="Image viewer" use:viewerFocus>
			<button
				bind:this={closeButton}
				class="close"
				data-initial-focus
				aria-label="Close lightbox"
				onclick={() => show()}>×</button
			>
			{@render actions(current, true)}
			<div
				class="stage"
				role="presentation"
				onwheel={(e) => {
					e.preventDefault();
					scale(zoom - e.deltaY * 0.002);
				}}
				onpointerdown={(e) => {
					// Dragging the raster must not move keyboard focus out of the dialog.
					e.preventDefault();
					if (zoom > 1) {
						drag = { x: e.clientX - x, y: e.clientY - y };
						e.currentTarget.setPointerCapture(e.pointerId);
					}
				}}
				onpointermove={move}
				onlostpointercapture={() => (drag = null)}
			>
				<img
					draggable="false"
					class="lightbox-image"
					alt={'Generated image ' + (visible.indexOf(current) + 1)}
					src={urls[current.imageId]}
					style:transform={'translate(' + x + 'px,' + y + 'px) scale(' + zoom + ')'}
				/>
			</div>
			<div class="controls">
				{#if ready.length > 1}<button
						disabled={!index}
						aria-label="Previous image"
						onclick={() => show(ready[index - 1])}>‹</button
					>{/if}
				<button aria-label="Zoom out" disabled={zoom === 1} onclick={() => scale(zoom / 1.25)}
					>−</button
				>
				<button aria-label="Reset zoom" onclick={() => scale(1)}>{Math.round(zoom * 100)}%</button>
				<button aria-label="Zoom in" disabled={zoom === 8} onclick={() => scale(zoom * 1.25)}
					>+</button
				>
				{#if ready.length > 1}<button
						disabled={index === ready.length - 1}
						aria-label="Next image"
						onclick={() => show(ready[index + 1])}>›</button
					>{/if}
			</div>
		</div>
	{/if}
	{#if action === 'details' && selected}
		<div
			class="overlay details"
			role="dialog"
			aria-modal="true"
			aria-label="Image details"
			use:modalOverlay={dismiss}
		>
			<section>
				<button class="close" aria-label="Close details" onclick={dismiss}>×</button>
				<h3>Image details</h3>
				<p>
					{selected.width} × {selected.height} · {selected.mimeType} · {selected.byteSize.toLocaleString()}
					bytes
				</p>
				{#if info}
					{#if info.model}<p>Model · {info.model}</p>{/if}
					{#if info.image.qualityTier}<p>Quality · {info.image.qualityTier}</p>{/if}
					{#if info.image.prompt}<strong>Generator prompt</strong>
						<p>{info.image.prompt}</p>{/if}
					{#if info.image.revisedPrompt}<strong>Provider revision</strong>
						<p>{info.image.revisedPrompt}</p>{/if}
				{:else}<p>{lookupFailed ? 'Additional details unavailable.' : 'Loading details…'}</p>{/if}
			</section>
		</div>
	{/if}
	<ConfirmDialog
		open={action === 'delete' || action === 'generate'}
		title={action === 'delete' ? 'Delete this image?' : 'Request another image?'}
		message={action === 'delete'
			? 'This permanently deletes only this image. The conversation will remain.'
			: 'Send the generator prompt in a new message using current settings. Charges may apply.'}
		confirmLabel={action === 'delete' ? 'Delete image' : 'Regenerate'}
		variant={action === 'delete' ? 'destructive' : 'primary'}
		{busy}
		oncancel={dismiss}
		onconfirm={confirm}
	/>
</div>

<style>
	.generated-image-block {
		container-type: inline-size;
	}
	.image-gallery {
		--columns: minmax(0, 1fr);
		display: grid;
		align-items: start;
		gap: var(--space-2);
		grid-template-columns: minmax(0, 1fr);
	}
	@container (min-width: 26rem) {
		.multi {
			grid-template-columns: repeat(2, minmax(0, 1fr));
		}
		.pair {
			grid-template-columns: var(--columns);
		}
	}
	@container (min-width: 38rem) {
		.many {
			grid-template-columns: repeat(3, minmax(0, 1fr));
		}
		.trio {
			grid-template-columns: var(--columns);
		}
	}
	.tile,
	.image-placeholder {
		position: relative;
		min-width: 0;
		width: 100%;
	}
	.image-placeholder {
		overflow: hidden;
		border-radius: var(--radius-md);
		aspect-ratio: 3/2;
	}
	.tile .image-placeholder {
		position: absolute;
		inset: 0;
		height: 100%;
		aspect-ratio: auto;
	}
	button {
		display: grid;
		place-items: center;
		border: none;
		padding: 0;
		cursor: pointer;
		background: transparent;
		color: inherit;
		font: inherit;
		text-decoration: none;
		border-radius: var(--radius-sm);
	}
	button:focus-visible {
		outline: 2px solid currentColor;
		outline-offset: -3px;
	}
	.image-btn,
	.gen-image {
		width: 100%;
		height: auto;
		border-radius: var(--radius-md);
	}
	.image-btn:focus-visible {
		outline-offset: 2px;
	}
	.gen-image {
		animation: appear var(--duration-fast) var(--ease-out);
	}
	@keyframes appear {
		from {
			opacity: 0.4;
		}
	}
	.problem {
		display: grid;
		place-content: center;
		text-align: center;
		gap: var(--space-2);
		height: 100%;
		font-size: var(--font-size-sm);
	}
	.problem button {
		text-decoration: underline;
	}
	.actions,
	.controls,
	.close {
		position: absolute;
		display: flex;
		align-items: center;
		justify-content: center;
		background: rgb(0 0 0 / 72%);
		color: white;
		border-radius: var(--radius-md);
	}
	.actions,
	.close {
		top: var(--space-2);
		right: var(--space-2);
	}
	.tile .actions {
		opacity: 0;
		pointer-events: none;
		transition: opacity var(--duration-fast) var(--ease-out);
	}
	/* A remote display can report hover: none while still delivering mouse hover. */
	.tile:hover .actions,
	.tile:focus-within .actions,
	.tile .actions.expanded {
		opacity: 1;
		pointer-events: auto;
	}
	.actions button,
	.controls button,
	.close {
		min-width: 2.25rem;
		min-height: 2.25rem;
	}
	.actions button:hover,
	.controls button:hover {
		background: rgb(255 255 255 / 18%);
	}
	svg {
		width: 1.1rem;
		height: 1.1rem;
		stroke: currentColor;
		stroke-width: 2;
		stroke-linecap: round;
		stroke-linejoin: round;
		fill: none;
	}
	.popup {
		position: absolute;
		right: 0;
		top: 100%;
		z-index: 2;
		background: var(--color-surface);
		color: var(--color-text-primary);
		padding: var(--space-1);
		border: 1px solid var(--color-border-subtle);
		border-radius: var(--radius-md);
		font-size: var(--font-size-sm);
		width: max-content;
	}
	.popup button {
		width: 100%;
		padding: 0 var(--space-3);
		justify-items: start;
	}
	.actions .popup button:hover {
		background: var(--color-state-hover-bg);
	}
	.popup .danger {
		color: var(--color-feedback-error-fg);
		border-top: 1px solid var(--color-border-subtle);
	}
	.overlay {
		position: fixed;
		inset: 0;
		z-index: calc(var(--z-modal) - 1);
		background: rgb(0 0 0 / 92%);
		display: grid;
		place-items: center;
		overscroll-behavior: contain;
	}
	.overlay > .close {
		left: var(--space-2);
		right: auto;
		font-size: 1.5rem;
	}
	.stage {
		position: absolute;
		inset: 4rem 0;
		display: grid;
		place-items: center;
		overflow: hidden;
		touch-action: none;
		grid-template: minmax(0, 1fr) / minmax(0, 1fr);
	}
	.lightbox-image {
		max-width: 100%;
		max-height: 100%;
		object-fit: contain;
		user-select: none;
	}
	.controls {
		bottom: var(--space-2);
		font-size: 1.25rem;
	}
	.controls button {
		padding: 0 var(--space-2);
	}
	.controls button:disabled {
		opacity: 0.45;
		cursor: default;
	}
	.details {
		z-index: var(--z-modal);
		background: rgb(0 0 0 / 52%);
	}
	section {
		position: relative;
		background: var(--color-surface);
		color: var(--color-text-primary);
		padding: var(--space-5);
		width: min(28rem, 92vw);
		max-height: 80dvh;
		overflow: auto;
		overflow-wrap: anywhere;
		border-radius: var(--radius-md);
	}
	section p {
		white-space: pre-wrap;
		margin: var(--space-3) 0;
	}
	@media (pointer: coarse) {
		.actions button,
		.controls button,
		.close {
			min-width: 2.8rem;
			min-height: 2.8rem;
		}
	}
	@media (prefers-reduced-motion: reduce) {
		.tile .actions {
			transition: none;
		}
		.gen-image {
			animation: none;
		}
	}
</style>
