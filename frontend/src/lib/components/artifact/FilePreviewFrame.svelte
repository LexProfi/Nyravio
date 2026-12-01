<!--
  Nyravio — Open-Source AI Workspace

  Copyright (c) 2026 Aleksandr Listopad.
  Developed by EvaCortex Lab.

  Licensed under the Apache License, Version 2.0 (the "License");
  You may not use this file except in compliance with the License.
  You may obtain a copy of the License at:

      https://www.apache.org/licenses/LICENSE-2.0

  SPDX-License-Identifier: Apache-2.0
-->
<script lang="ts">
	import { onDestroy } from 'svelte';
	import type { ArtifactFile } from '#lib/artifact/types.ts';
	import { resolveFileReferences } from '#lib/artifact/file-tree-utils.ts';
	import { injectIntoFullHtmlWithListener, wrapFragmentHtml } from '#lib/artifact/sandbox-html.ts';

	let {
		entryFile,
		files,
		dark = false
	}: {
		entryFile: ArtifactFile;
		files: ArtifactFile[];
		dark?: boolean;
	} = $props();

	let iframeLoaded = $state(false);
	let previewFrame: HTMLIFrameElement | undefined = $state();
	let iframeCrashed = $state(false);
	let crashTimer: ReturnType<typeof setTimeout> | null = null;

	// Blob URL for sandbox isolation — blob documents have their own CSP context,
	// unlike srcdoc which inherits the parent page's CSP.
	let blobUrl = $state<string | null>(null);

	$effect(() => {
		const html = sandboxDoc;
		if (!html) {
			blobUrl = null;
			return;
		}
		const blob = new Blob([html], { type: 'text/html' });
		const url = URL.createObjectURL(blob);
		blobUrl = url;
		return () => URL.revokeObjectURL(url);
	});

	const sandboxDoc = $derived.by(() => {
		const theme = dark ? 'dark' : 'light';
		const bgColor = dark ? '#1a1a2e' : '#ffffff';
		const textColor = dark ? '#e0e0e0' : '#1a1a2e';

		// Resolve the entry directory for relative path resolution
		const entryPath = entryFile.path.replace(/^\/+/, '');
		const lastSlash = entryPath.lastIndexOf('/');
		const entryDir = lastSlash >= 0 ? entryPath.slice(0, lastSlash) : '';

		// Inline all file references
		const html = resolveFileReferences(entryFile.content, files, entryDir);
		const isFullHtml = /^\s*<!doctype\s|^\s*<html[\s>]/i.test(html);

		if (isFullHtml) {
			return injectIntoFullHtmlWithListener(html, theme);
		}
		return wrapFragmentHtml(html, theme, bgColor, textColor);
	});

	function handleMessage(e: MessageEvent) {
		if (!previewFrame || e.source !== previewFrame.contentWindow) return;
		if (!e.data || typeof e.data !== 'object') return;
		if (e.data.type === 'nyravio:rendered') {
			iframeLoaded = true;
			iframeCrashed = false;
		}
	}

	$effect(() => {
		window.addEventListener('message', handleMessage);
		return () => window.removeEventListener('message', handleMessage);
	});

	// Crash detection: if iframe hasn't loaded within 5s
	$effect(() => {
		if (iframeLoaded) {
			if (crashTimer) clearTimeout(crashTimer);
			return;
		}

		crashTimer = setTimeout(() => {
			if (!iframeLoaded) {
				iframeCrashed = true;
			}
		}, 5000);

		return () => {
			if (crashTimer) clearTimeout(crashTimer);
		};
	});

	// Reset state when entry file changes
	$effect(() => {
		void entryFile.path;
		iframeLoaded = false;
		iframeCrashed = false;
	});

	// Theme sync via postMessage
	$effect(() => {
		if (previewFrame?.contentWindow) {
			previewFrame.contentWindow.postMessage(
				{ type: 'nyravio:theme', theme: dark ? 'dark' : 'light' },
				'*'
			);
		}
	});

	onDestroy(() => {
		if (crashTimer) clearTimeout(crashTimer);
	});
</script>

<div class="file-preview-frame">
	{#if !iframeLoaded && !iframeCrashed}
		<div class="preview-loading" aria-label="Loading preview" aria-busy="true">
			<div class="shimmer" style="width: 80%"></div>
			<div class="shimmer" style="width: 60%"></div>
			<div class="shimmer" style="width: 70%"></div>
		</div>
	{/if}

	{#if iframeCrashed}
		<div class="preview-crashed">
			<svg
				width="24"
				height="24"
				viewBox="0 0 24 24"
				fill="none"
				stroke="currentColor"
				stroke-width="2"
				stroke-linecap="round"
				stroke-linejoin="round"
				aria-hidden="true"
			>
				<circle cx="12" cy="12" r="10" />
				<line x1="12" y1="8" x2="12" y2="12" />
				<line x1="12" y1="16" x2="12.01" y2="16" />
			</svg>
			<p class="crash-text">Preview failed to load. Try switching back to code view.</p>
		</div>
	{:else}
		{#if blobUrl}
			<iframe
				bind:this={previewFrame}
				class="preview-iframe"
				src={blobUrl}
				sandbox="allow-scripts"
				referrerpolicy="no-referrer"
				title="Web project preview"
				style:visibility={iframeLoaded ? 'visible' : 'hidden'}
			></iframe>
		{/if}
	{/if}
</div>

<style>
	.file-preview-frame {
		width: 100%;
		height: 100%;
		position: relative;
		overflow: hidden;
		background: var(--color-surface);
	}

	.preview-iframe {
		width: 100%;
		height: 100%;
		border: none;
	}

	.preview-loading {
		position: absolute;
		inset: 0;
		display: flex;
		flex-direction: column;
		gap: var(--space-2);
		padding: var(--space-4);
	}

	.shimmer {
		height: 16px;
		border-radius: var(--radius-sm);
		background: linear-gradient(
			90deg,
			var(--color-state-hover-bg) 25%,
			var(--color-surface-elevated) 50%,
			var(--color-state-hover-bg) 75%
		);
		background-size: 200% 100%;
		animation: shimmer 1.5s ease-in-out infinite;
	}

	@keyframes shimmer {
		0% {
			background-position: 200% 0;
		}
		100% {
			background-position: -200% 0;
		}
	}

	.preview-crashed {
		display: flex;
		flex-direction: column;
		align-items: center;
		justify-content: center;
		gap: var(--space-2);
		height: 100%;
		color: var(--color-text-tertiary);
	}

	.crash-text {
		font-size: var(--font-size-sm);
		text-align: center;
		max-width: 300px;
	}

	@media (prefers-reduced-motion: reduce) {
		.shimmer {
			animation: none;
		}
	}
</style>
