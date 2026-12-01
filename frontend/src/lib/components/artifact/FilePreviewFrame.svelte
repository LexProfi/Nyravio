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

	const sandboxDoc = $derived.by(() => {
		const theme = dark ? 'dark' : 'light';
		const bgColor = dark ? '#1a1a2e' : '#ffffff';
		const textColor = dark ? '#e0e0e0' : '#1a1a2e';

		// Resolve the entry directory for relative path resolution
		const entryPath = entryFile.path.replace(/^\/+/, '');
		const lastSlash = entryPath.lastIndexOf('/');
		const entryDir = lastSlash >= 0 ? entryPath.slice(0, lastSlash) : '';

		// Inline all file references
		let html = resolveFileReferences(entryFile.content, files, entryDir);

		const closeScript = '<' + '/script>';
		const cspMeta = `<meta http-equiv="Content-Security-Policy" content="default-src 'unsafe-inline' 'unsafe-eval' data: blob:; connect-src 'none'; form-action 'none'">`;
		const themeScript =
			`<script>` +
			`try{window.parent.postMessage({type:'nyravio:rendered'},'*')}catch(e){}` +
			`window.addEventListener('message',function(e){` +
			`if(e.data&&e.data.type==='nyravio:theme'){` +
			`document.documentElement.setAttribute('data-theme',e.data.theme);` +
			`document.documentElement.style.colorScheme=e.data.theme;` +
			`var bg=e.data.theme==='dark'?'#1a1a2e':'#ffffff';` +
			`var fg=e.data.theme==='dark'?'#e0e0e0':'#1a1a2e';` +
			`document.body.style.background=bg;document.body.style.color=fg;}});` +
			closeScript;

		const isFullHtml = /^\s*<!doctype\s|^\s*<html[\s>]/i.test(html);

		if (isFullHtml) {
			// Inject CSP + theme script into existing <head>
			const initScript =
				`<script>` +
				`document.documentElement.setAttribute('data-theme','${theme}');` +
				`document.documentElement.style.colorScheme='${theme}';` +
				closeScript;
			html = html.replace(/<head([^>]*)>/i, `<head$1>${cspMeta}${initScript}${themeScript}`);
			return html;
		}

		// Wrap fragment content in full HTML
		return (
			`<!DOCTYPE html>` +
			`<html data-theme="${theme}" style="color-scheme:${theme}">` +
			`<head><meta charset="utf-8">` +
			`<meta name="viewport" content="width=device-width,initial-scale=1">` +
			cspMeta +
			`<style>*,*::before,*::after{box-sizing:border-box}` +
			`html,body{margin:0;padding:0;min-height:100vh;` +
			`font-family:-apple-system,BlinkMacSystemFont,'Segoe UI',Roboto,sans-serif;` +
			`background:${bgColor};color:${textColor}}</style></head><body>` +
			html +
			themeScript +
			`</body></html>`
		);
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
		<iframe
			bind:this={previewFrame}
			class="preview-iframe"
			srcdoc={sandboxDoc}
			sandbox="allow-scripts"
			referrerpolicy="no-referrer"
			title="Web project preview"
			style:visibility={iframeLoaded ? 'visible' : 'hidden'}
		></iframe>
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
