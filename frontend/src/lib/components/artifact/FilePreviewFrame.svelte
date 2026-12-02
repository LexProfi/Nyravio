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
	import { onDestroy, untrack } from 'svelte';
	import type { ArtifactFile } from '#lib/artifact/types.ts';
	import { SANDBOX_RUNTIME_URL, wrapFragmentHtml } from '#lib/artifact/sandbox-html.ts';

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
	let renderKey = $state(0);
	let sandboxReady = $state(false);
	let initSent = $state(false);

	// Build the HTML for the sandbox. For fragments, wrap in a document.
	// For full HTML, pass as-is — the sandbox runtime handles theme/render.
	// File references are resolved inside the sandbox (R4-11 resource isolation).
	const sandboxHtml = $derived.by(() => {
		const theme = dark ? 'dark' : 'light';
		const bgColor = dark ? '#1a1a2e' : '#ffffff';
		const textColor = dark ? '#e0e0e0' : '#1a1a2e';
		const isFullHtml = /^\s*<!doctype\s|^\s*<html[\s>]/i.test(entryFile.content);

		if (isFullHtml) {
			return entryFile.content;
		}
		return wrapFragmentHtml(entryFile.content, theme, bgColor, textColor);
	});

	// Build files map for the sandbox runtime to resolve references.
	// Each file is indexed under its canonical project-relative key (no
	// leading slash) and also under a relative-to-entry-directory key so
	// the sandbox resolveLocal can find it via either form. The /-prefixed
	// variant handles absolute paths in HTML src/href attributes.
	const filesMap = $derived.by(() => {
		const entryPath = entryFile.path.replace(/^\/+/, '');
		const lastSlash = entryPath.lastIndexOf('/');
		const entryDir = lastSlash >= 0 ? entryPath.slice(0, lastSlash) : '';

		const map: Record<string, string> = {};
		for (const f of files) {
			const clean = f.path.replace(/^\/+/, '');
			// Canonical project-relative key
			map[clean] = f.content;
			map['/' + clean] = f.content;
			// Relative-to-entry key (for src="styles.css" in entry HTML)
			if (entryDir && clean.startsWith(entryDir + '/')) {
				const rel = clean.slice(entryDir.length + 1);
				map[rel] = f.content;
			}
		}
		return map;
	});

	// When any file content or path changes, reload the sandbox — not just
	// the entry file, since CSS/JS dependencies are resolved inside the
	// sandbox. Tracking both path and content ensures rename, add, remove
	// and content edits all trigger a fresh render cycle.
	$effect(() => {
		void entryFile.path;
		for (const f of files) {
			void f.path;
			void f.content;
		}
		renderKey = untrack(() => renderKey) + 1;
		sandboxReady = false;
		initSent = false;
		iframeLoaded = false;
		iframeCrashed = false;
	});

	const sandboxUrl = $derived(`${SANDBOX_RUNTIME_URL}?r=${renderKey}`);

	function sendContentToSandbox() {
		if (!previewFrame?.contentWindow || !sandboxHtml) return;
		// Compute entry directory for sandbox-side path resolution
		const entryPath = entryFile.path.replace(/^\/+/, '');
		const lastSlash = entryPath.lastIndexOf('/');
		const entryDir = lastSlash >= 0 ? entryPath.slice(0, lastSlash) : '';

		previewFrame.contentWindow.postMessage(
			{
				type: 'nyravio:sandbox-init',
				html: sandboxHtml,
				theme: dark ? 'dark' : 'light',
				files: filesMap,
				entryDir,
				generation: renderKey
			},
			'*'
		);
	}

	function handleMessage(e: MessageEvent) {
		if (!previewFrame || e.source !== previewFrame.contentWindow) return;
		if (!e.data || typeof e.data !== 'object') return;
		if (e.data.type === 'nyravio:sandbox-ready') {
			if (initSent) return; // Already sent init for this renderKey
			// Reject stale ready from a previous iframe document that raced
			// with a renderKey change. The sandbox includes the URL's ?r= param
			// so we can distinguish which document sent the message.
			if (e.data.renderKey != null && e.data.renderKey !== renderKey) return;
			sandboxReady = true;
			initSent = true;
			sendContentToSandbox();
		} else if (e.data.type === 'nyravio:rendered') {
			if (e.data.generation !== renderKey) return;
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

	// Theme sync via postMessage — the sandbox runtime handles theme
	// updates without requiring a full reload. Generation is included
	// so the runtime rejects stale theme messages from previous instances.
	$effect(() => {
		if (sandboxReady && previewFrame?.contentWindow) {
			previewFrame.contentWindow.postMessage(
				{ type: 'nyravio:theme', theme: dark ? 'dark' : 'light', generation: renderKey },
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
		{#if sandboxUrl}
			<iframe
				bind:this={previewFrame}
				class="preview-iframe"
				src={sandboxUrl}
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
