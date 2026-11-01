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
	import Spinner from './Spinner.svelte';
	import Button from './Button.svelte';
	import { corpusStore } from '#lib/corpus/store.svelte.ts';
	import { downloadFile } from '#lib/api/client.ts';

	interface Props {
		open: boolean;
		onclose: () => void;
	}

	let { open, onclose }: Props = $props();

	let modalRef: HTMLDivElement | undefined = $state(undefined);

	const TEXT_MIME_PREFIXES = ['text/'];
	const TEXT_MIME_EXACT = [
		'application/json',
		'application/xml',
		'application/javascript',
		'application/x-yaml',
		'application/x-sh'
	];

	function isTextContent(): boolean {
		const ct = corpusStore.previewContentType;
		if (!ct) return false;
		return TEXT_MIME_PREFIXES.some((p) => ct.startsWith(p)) || TEXT_MIME_EXACT.includes(ct);
	}

	function isImageContent(): boolean {
		const ct = corpusStore.previewContentType;
		if (!ct) return false;
		return ct.startsWith('image/');
	}

	function handleDownload() {
		if (corpusStore.previewFileId && corpusStore.previewFilename) {
			downloadFile(corpusStore.previewFileId, corpusStore.previewFilename);
		}
	}

	function handleKeydown(e: KeyboardEvent) {
		if (e.key === 'Escape') {
			onclose();
		} else if (e.key === 'Tab' && modalRef) {
			const focusable = modalRef.querySelectorAll<HTMLElement>(
				'button, [href], input, select, textarea, [tabindex]:not([tabindex="-1"])'
			);
			if (focusable.length === 0) return;
			const first = focusable[0];
			const last = focusable[focusable.length - 1];
			if (e.shiftKey && document.activeElement === first) {
				e.preventDefault();
				last.focus();
			} else if (!e.shiftKey && document.activeElement === last) {
				e.preventDefault();
				first.focus();
			}
		}
	}

	function autoFocusModal(node: HTMLDivElement) {
		const close = node.querySelector<HTMLElement>('.preview-close');
		if (close) close.focus();
	}
</script>

{#if open}
	<div class="preview-backdrop" onclick={onclose} role="presentation"></div>
	<div
		class="preview-modal"
		role="dialog"
		aria-modal="true"
		aria-labelledby="preview-title"
		tabindex="-1"
		onkeydown={handleKeydown}
		bind:this={modalRef}
		use:autoFocusModal
	>
		<div class="preview-header">
			<div class="preview-header-info">
				<h2 id="preview-title" class="preview-title">
					{corpusStore.previewFilename ?? 'Preview'}
				</h2>
				{#if corpusStore.previewContentType}
					<span class="preview-type">{corpusStore.previewContentType}</span>
				{/if}
			</div>
			<div class="preview-header-actions">
				<Button variant="ghost" size="sm" onclick={handleDownload}>Download</Button>
				<button type="button" class="preview-close" onclick={onclose} aria-label="Close preview"
					>&times;</button
				>
			</div>
		</div>

		<div class="preview-body">
			{#if corpusStore.isLoadingPreview}
				<div class="preview-loading">
					<Spinner size="md" />
				</div>
			{:else if isTextContent() && corpusStore.previewContent !== null}
				<pre class="preview-text"><code>{corpusStore.previewContent}</code></pre>
			{:else if isImageContent() && corpusStore.previewBlobUrl}
				<img
					class="preview-image"
					src={corpusStore.previewBlobUrl}
					alt={corpusStore.previewFilename ?? 'Preview'}
				/>
			{:else if !corpusStore.isLoadingPreview}
				<div class="preview-unsupported">
					<p>Preview not available for this file type.</p>
					<Button variant="secondary" size="sm" onclick={handleDownload}>Download file</Button>
				</div>
			{/if}
		</div>
	</div>
{/if}

<style>
	.preview-backdrop {
		position: fixed;
		inset: 0;
		background-color: var(--color-overlay);
		z-index: var(--z-modal);
		backdrop-filter: blur(var(--blur-sm));
	}

	.preview-modal {
		position: fixed;
		top: 50%;
		left: 50%;
		transform: translate(-50%, -50%);
		width: calc(100% - var(--space-8));
		max-width: 800px;
		max-height: 80vh;
		background: var(--color-surface-elevated);
		border-radius: var(--radius-lg);
		box-shadow: var(--shadow-lg);
		z-index: calc(var(--z-modal) + 1);
		display: flex;
		flex-direction: column;
		overflow: hidden;
	}

	.preview-header {
		display: flex;
		align-items: center;
		justify-content: space-between;
		gap: var(--space-3);
		padding: var(--space-3) var(--space-4);
		border-bottom: 1px solid var(--color-border-subtle);
		flex-shrink: 0;
	}

	.preview-header-info {
		display: flex;
		align-items: baseline;
		gap: var(--space-2);
		min-width: 0;
		flex: 1;
	}

	.preview-title {
		font-size: var(--font-size-sm);
		font-weight: var(--font-weight-semibold);
		color: var(--color-text-primary);
		margin: 0;
		overflow: hidden;
		text-overflow: ellipsis;
		white-space: nowrap;
	}

	.preview-type {
		font-size: var(--font-size-xs);
		color: var(--color-text-tertiary);
		white-space: nowrap;
		flex-shrink: 0;
	}

	.preview-header-actions {
		display: flex;
		align-items: center;
		gap: var(--space-1_5);
		flex-shrink: 0;
	}

	.preview-close {
		display: flex;
		align-items: center;
		justify-content: center;
		width: var(--space-8);
		height: var(--space-8);
		border: none;
		background: none;
		color: var(--color-text-tertiary);
		cursor: pointer;
		font-size: var(--font-size-lg);
		border-radius: var(--radius-sm);
	}

	.preview-close:hover {
		color: var(--color-text-primary);
		background: var(--color-state-hover-bg);
	}

	.preview-close:focus-visible {
		outline: 2px solid var(--color-border-focus);
		outline-offset: 2px;
	}

	.preview-body {
		flex: 1;
		overflow: auto;
		min-height: 200px;
	}

	.preview-loading {
		display: flex;
		justify-content: center;
		align-items: center;
		padding: var(--space-12);
	}

	.preview-text {
		margin: 0;
		padding: var(--space-4);
		font-family: var(--font-family-mono, monospace);
		font-size: var(--font-size-xs);
		line-height: var(--leading-relaxed);
		color: var(--color-text-primary);
		white-space: pre-wrap;
		word-break: break-word;
		overflow-x: auto;
	}

	.preview-text code {
		font-family: inherit;
	}

	.preview-image {
		display: block;
		max-width: 100%;
		max-height: calc(80vh - 60px);
		object-fit: contain;
		margin: var(--space-4) auto;
	}

	.preview-unsupported {
		display: flex;
		flex-direction: column;
		align-items: center;
		gap: var(--space-3);
		padding: var(--space-12) var(--space-4);
		text-align: center;
	}

	.preview-unsupported p {
		font-size: var(--font-size-sm);
		color: var(--color-text-tertiary);
		margin: 0;
	}

	@media (prefers-reduced-motion: reduce) {
		.preview-close {
			transition: none;
		}
	}
</style>
