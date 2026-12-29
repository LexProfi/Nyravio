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
	import { onDestroy, untrack } from 'svelte';
	import { themeStore } from '#lib/theme/store.svelte.ts';
	import { downloadSource } from './artifact-format';
	import { SANDBOX_RUNTIME_URL, wrapFragmentHtml } from '#lib/artifact/sandbox-html.ts';

	let {
		content,
		isStreaming,
		webPage = false,
		isEditing = false,
		onstartedit,
		oncontentchange
	}: {
		content: string;
		isStreaming: boolean;
		webPage?: boolean;
		isEditing?: boolean;
		onstartedit?: () => void;
		oncontentchange?: (content: string) => void;
	} = $props();

	let showSource = $state(false);
	let previewWidth = $state(0);
	let copied = $state(false);
	let copyTimeout: ReturnType<typeof setTimeout> | null = null;
	let iframeLoaded = $state(false);
	let sandboxFrame: HTMLIFrameElement | undefined = $state();
	let iframeCrashed = $state(false);
	let crashMessage = $state<string | null>(null);

	const hasContent = $derived(content.trim().length > 0);
	const canPreview = $derived(hasContent && !isStreaming);
	const isDark = $derived(themeStore.resolved === 'dark');
	const canEdit = $derived(!isStreaming && onstartedit !== undefined);

	let editBuffer = $state('');
	let debouncedContent = $state('');
	let debounceTimer: ReturnType<typeof setTimeout> | null = null;
	let wasEditingLast = false;

	$effect(() => {
		const editing = isEditing;
		if (editing && !wasEditingLast) {
			editBuffer = content;
			debouncedContent = content;
		}
		wasEditingLast = editing;
	});

	$effect(() => {
		if (!isEditing) return;
		const buf = editBuffer;
		if (debounceTimer) clearTimeout(debounceTimer);
		debounceTimer = setTimeout(() => {
			debouncedContent = buf;
		}, 400);
		return () => {
			if (debounceTimer) clearTimeout(debounceTimer);
		};
	});

	function handleEditChange(newContent: string) {
		editBuffer = newContent;
		oncontentchange?.(newContent);
	}

	function buildSandboxHtml(source: string, dark: boolean): string {
		const theme = dark ? 'dark' : 'light';
		const bgColor = dark ? '#1a1a2e' : '#ffffff';
		const textColor = dark ? '#e0e0e0' : '#1a1a2e';
		const isFullHtml = /^\s*<!doctype\s|^\s*<html[\s>]/i.test(source);

		const html = isFullHtml ? source : wrapFragmentHtml(source, theme, bgColor, textColor);
		if (!webPage) return html;
		// Tighten the runtime's response policy before parsing any static page content.
		const policy = `<meta http-equiv="Content-Security-Policy" content="script-src 'none'; frame-src 'none'">`;
		return html.replace(/^(?:\s*<!doctype\s+html\s*>)?/i, '$&' + policy);
	}

	const sandboxDoc = $derived.by(() => {
		if (!canPreview || showSource) {
			if (!isEditing) return '';
			const dark = themeStore.resolved === 'dark';
			return buildSandboxHtml(debouncedContent, dark);
		}
		const dark = themeStore.resolved === 'dark';
		return buildSandboxHtml(isEditing ? debouncedContent : content, dark);
	});

	// Sandbox iframe loads /_sandbox/runtime.html via HTTP — the response
	// carries its own Content-Security-Policy header, which persists through
	// document.open/write/close. Content is delivered via postMessage after
	// the runtime signals readiness. renderKey changes on every content/theme
	// update, triggering an iframe navigation (reload) to re-initialize.
	let renderKey = $state(0);
	let initSent = $state(false);

	$effect(() => {
		const html = sandboxDoc;
		if (!html) return;
		renderKey = untrack(() => renderKey) + 1;
		initSent = false;
		iframeLoaded = false;
		pendingCopyText = null;
	});

	const sandboxUrl = $derived(sandboxDoc ? `${SANDBOX_RUNTIME_URL}?r=${renderKey}` : null);

	function sendContentToSandbox() {
		if (!sandboxFrame?.contentWindow || !sandboxDoc) return;
		sandboxFrame.contentWindow.postMessage(
			{
				type: 'nyravio:sandbox-init',
				html: sandboxDoc,
				theme: themeStore.resolved === 'dark' ? 'dark' : 'light',
				generation: renderKey
			},
			'*'
		);
	}

	// Pending copy text from sandbox — stored until the user performs an
	// explicit action (click) to write it to the clipboard. Auto-writing
	// to clipboard from sandboxed content is a security concern because
	// the user may not expect arbitrary text from artifacts to overwrite
	// their clipboard.
	let pendingCopyText = $state<string | null>(null);

	function handleMessage(e: MessageEvent) {
		if (!sandboxFrame || e.source !== sandboxFrame.contentWindow) return;
		if (!e.data || typeof e.data !== 'object') return;

		if (e.data.type === 'nyravio:sandbox-ready') {
			if (initSent) return; // Already sent init for this renderKey
			// Reject stale or incomplete ready messages — renderKey is mandatory.
			// A missing/null renderKey fails strict equality and is rejected.
			if (e.data.renderKey !== renderKey) return;
			initSent = true;
			sendContentToSandbox();
		} else if (e.data.type === 'nyravio:rendered') {
			// Reject stale rendered signals from previous generations.
			if (e.data.generation !== renderKey) return;
			iframeLoaded = true;
			iframeCrashed = false;
		} else if (e.data.type === 'nyravio:copy' && typeof e.data.text === 'string') {
			// Reject clipboard from stale sandbox instances.
			if (e.data.generation !== renderKey) return;
			// Store for user-initiated clipboard write — limit size to prevent flooding.
			pendingCopyText = e.data.text.slice(0, 1_000_000);
		}
	}

	function confirmCopy() {
		if (pendingCopyText) {
			navigator.clipboard.writeText(pendingCopyText).catch(() => {});
			pendingCopyText = null;
		}
	}

	function dismissCopy() {
		pendingCopyText = null;
	}

	$effect(() => {
		if (!canPreview || showSource) return;
		window.addEventListener('message', handleMessage);
		return () => window.removeEventListener('message', handleMessage);
	});

	$effect(() => {
		if (!canPreview || showSource) {
			iframeLoaded = false;
			iframeCrashed = false;
			crashMessage = null;
		}
	});

	let crashTimer: ReturnType<typeof setTimeout> | null = null;

	$effect(() => {
		if (!canPreview || showSource || iframeLoaded) {
			if (crashTimer) clearTimeout(crashTimer);
			return;
		}

		crashTimer = setTimeout(() => {
			if (!iframeLoaded && canPreview && !showSource) {
				iframeCrashed = true;
				crashMessage =
					'The interactive component stopped responding. View the source below or download it to run externally.';
			}
		}, 5000);

		return () => {
			if (crashTimer) clearTimeout(crashTimer);
		};
	});

	onDestroy(() => {
		if (copyTimeout) clearTimeout(copyTimeout);
		if (crashTimer) clearTimeout(crashTimer);
		if (debounceTimer) clearTimeout(debounceTimer);
	});

	function copySource() {
		navigator.clipboard.writeText(content).catch(() => {});
		copied = true;
		if (copyTimeout) clearTimeout(copyTimeout);
		copyTimeout = setTimeout(() => {
			copied = false;
		}, 2000);
	}

	function downloadHtml() {
		downloadSource(
			isEditing ? editBuffer : content,
			webPage ? 'document' : 'component',
			webPage ? 'document' : 'interactive_component',
			'html',
			isStreaming
		);
	}
</script>

<div class="ic-renderer">
	<div class="ic-header">
		{#if webPage && !showSource && !isEditing}
			<select aria-label="Preview width" bind:value={previewWidth}>
				<option value={0}>Fit</option>
				<option value={390}>Mobile · 390</option>
				<option value={768}>Tablet · 768</option>
				<option value={1280}>Desktop · 1280</option>
			</select>
		{:else}<span class="ic-label">{webPage ? 'Web page' : 'Interactive Component'}</span>{/if}
		<div class="header-actions">
			<button
				type="button"
				class="header-action-btn"
				onclick={() => (showSource = !showSource)}
				aria-label={showSource ? 'Show preview' : 'View source'}
			>
				{#if showSource}
					<svg
						width="13"
						height="13"
						viewBox="0 0 24 24"
						fill="none"
						stroke="currentColor"
						stroke-width="2"
						stroke-linecap="round"
						stroke-linejoin="round"
						aria-hidden="true"
					>
						<rect x="2" y="3" width="20" height="14" rx="2" />
						<line x1="8" y1="21" x2="16" y2="21" />
						<line x1="12" y1="17" x2="12" y2="21" />
					</svg>
					Preview
				{:else}
					<svg
						width="13"
						height="13"
						viewBox="0 0 24 24"
						fill="none"
						stroke="currentColor"
						stroke-width="2"
						stroke-linecap="round"
						stroke-linejoin="round"
						aria-hidden="true"
					>
						<polyline points="16 18 22 12 16 6" />
						<polyline points="8 6 2 12 8 18" />
					</svg>
					Source
				{/if}
			</button>
			{#if hasContent}
				<button
					type="button"
					class="header-action-btn"
					onclick={downloadHtml}
					aria-label="Download HTML"
				>
					<svg
						width="13"
						height="13"
						viewBox="0 0 24 24"
						fill="none"
						stroke="currentColor"
						stroke-width="2"
						stroke-linecap="round"
						stroke-linejoin="round"
						aria-hidden="true"
					>
						<path d="M21 15v4a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2v-4" />
						<polyline points="7 10 12 15 17 10" />
						<line x1="12" y1="15" x2="12" y2="3" />
					</svg>
					HTML
				</button>
			{/if}
			{#if canEdit && !isEditing}
				<button
					type="button"
					class="header-action-btn edit-btn"
					onclick={onstartedit}
					aria-label="Edit"
					title="Edit"
				>
					<svg
						width="13"
						height="13"
						viewBox="0 0 24 24"
						fill="none"
						stroke="currentColor"
						stroke-width="2"
						stroke-linecap="round"
						stroke-linejoin="round"
						aria-hidden="true"
					>
						<path d="M11 4H4a2 2 0 0 0-2 2v14a2 2 0 0 0 2 2h14a2 2 0 0 0 2-2v-7" />
						<path d="M18.5 2.5a2.121 2.121 0 0 1 3 3L12 15l-4 1 1-4 9.5-9.5z" />
					</svg>
					Edit
				</button>
			{/if}
			<button
				type="button"
				class="header-action-btn"
				onclick={copySource}
				aria-label={copied ? 'Copied' : 'Copy source'}
			>
				{#if copied}
					<svg
						width="13"
						height="13"
						viewBox="0 0 24 24"
						fill="none"
						stroke="currentColor"
						stroke-width="2"
						stroke-linecap="round"
						stroke-linejoin="round"
						aria-hidden="true"
					>
						<polyline points="20 6 9 17 4 12" />
					</svg>
					Copied
				{:else}
					<svg
						width="13"
						height="13"
						viewBox="0 0 24 24"
						fill="none"
						stroke="currentColor"
						stroke-width="2"
						stroke-linecap="round"
						stroke-linejoin="round"
						aria-hidden="true"
					>
						<rect x="9" y="9" width="13" height="13" rx="2" ry="2" />
						<path d="M5 15H4a2 2 0 0 1-2-2V4a2 2 0 0 1 2-2h9a2 2 0 0 1 2 2v1" />
					</svg>
					Copy
				{/if}
			</button>
		</div>
	</div>

	{#if pendingCopyText}
		<div class="copy-banner" role="alert">
			<span class="copy-banner-text">Component wants to copy to clipboard</span>
			<button type="button" class="copy-banner-btn confirm" onclick={confirmCopy}>Allow</button>
			<button type="button" class="copy-banner-btn dismiss" onclick={dismissCopy}>Dismiss</button>
		</div>
	{/if}

	{#if isEditing}
		<div class="edit-split-view">
			<div class="edit-panel">
				{#await import('./CodeEditor.svelte')}
					<div class="editor-loading-fallback" aria-label="Loading editor" aria-busy="true">
						<div class="shimmer-line" style="width: 80%"></div>
						<div class="shimmer-line" style="width: 60%"></div>
						<div class="shimmer-line" style="width: 70%"></div>
					</div>
				{:then CodeEditorModule}
					<CodeEditorModule.default
						code={content}
						language="html"
						dark={isDark}
						onchange={handleEditChange}
					/>
				{/await}
			</div>
			<div class="preview-panel">
				<div class="preview-container">
					{#if !iframeLoaded}
						<div class="loading-overlay">
							<div class="shimmer-block" aria-label="Loading component..."></div>
						</div>
					{/if}
					{#if sandboxUrl}
						<iframe
							bind:this={sandboxFrame}
							class="sandbox-frame"
							class:loaded={iframeLoaded}
							src={sandboxUrl}
							sandbox="allow-scripts"
							title="Interactive component preview"
							referrerpolicy="no-referrer"
						></iframe>
					{/if}
				</div>
			</div>
		</div>
	{:else if showSource}
		<div class="source-content">
			<pre class="source-pre"><code
					>{content}{#if isStreaming}<span class="streaming-cursor" aria-hidden="true"
						></span>{/if}</code
				></pre>
		</div>
	{:else if isStreaming}
		<div class="streaming-container">
			<div class="source-content">
				<pre class="source-pre"><code
						>{content}<span class="streaming-cursor" aria-hidden="true"></span></code
					></pre>
			</div>
			<div class="streaming-indicator" aria-live="polite">Generating...</div>
		</div>
	{:else if iframeCrashed}
		<div class="crash-container">
			<div class="crash-message">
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
					<circle cx="12" cy="12" r="10" />
					<line x1="12" y1="8" x2="12" y2="12" />
					<line x1="12" y1="16" x2="12.01" y2="16" />
				</svg>
				<span>{crashMessage}</span>
			</div>
			<pre class="crash-source"><code>{content}</code></pre>
		</div>
	{:else if canPreview}
		<div class="preview-container" class:fixed-preview={webPage && previewWidth > 0}>
			{#if !iframeLoaded}
				<div class="loading-overlay">
					<div class="shimmer-block" aria-label="Loading component..."></div>
				</div>
			{/if}
			{#if sandboxUrl}
				<iframe
					bind:this={sandboxFrame}
					class="sandbox-frame"
					style:width={webPage && previewWidth > 0 ? previewWidth + 'px' : undefined}
					class:loaded={iframeLoaded}
					src={sandboxUrl}
					sandbox="allow-scripts"
					title="Interactive component preview"
					referrerpolicy="no-referrer"
				></iframe>
			{/if}
		</div>
	{:else}
		<div class="empty-container">
			<p>No interactive component content</p>
		</div>
	{/if}
</div>

<style>
	.ic-renderer {
		display: flex;
		flex-direction: column;
		height: 100%;
		overflow: hidden;
	}

	.ic-header {
		display: flex;
		align-items: center;
		justify-content: space-between;
		padding: var(--space-2) var(--space-3);
		border-bottom: 1px solid var(--color-border-subtle);
		font-size: var(--font-size-xs);
		color: var(--color-text-secondary);
		font-weight: var(--font-weight-medium);
		flex-shrink: 0;
		gap: var(--space-2);
	}

	.ic-label {
		color: var(--color-text-tertiary);
		flex-shrink: 0;
	}

	.header-actions {
		display: flex;
		align-items: center;
		gap: var(--space-1);
		flex-wrap: wrap;
	}

	.header-action-btn {
		display: flex;
		align-items: center;
		gap: var(--space-1);
		padding: var(--space-1) var(--space-2);
		border: none;
		background: none;
		color: var(--color-text-secondary);
		cursor: pointer;
		font-size: var(--font-size-xs);
		border-radius: var(--radius-sm);
		font-family: var(--font-sans);
		transition:
			background-color var(--duration-fast) var(--ease-out),
			color var(--duration-fast) var(--ease-out);
	}

	.header-action-btn:hover {
		background: var(--color-state-hover-bg);
		color: var(--color-text-primary);
	}

	.header-action-btn:focus-visible {
		outline: 2px solid var(--color-border-focus);
		outline-offset: 2px;
	}

	.source-content {
		flex: 1;
		overflow: auto;
	}

	.source-pre {
		margin: 0;
		padding: var(--space-4);
		font-family: var(--font-mono);
		font-size: var(--font-size-sm);
		line-height: var(--line-height-relaxed);
		color: var(--color-text-primary);
		white-space: pre-wrap;
		word-break: break-word;
	}

	.streaming-container {
		flex: 1;
		display: flex;
		flex-direction: column;
		overflow: hidden;
		position: relative;
	}

	.streaming-container .source-content {
		flex: 1;
		overflow: auto;
	}

	.streaming-indicator {
		position: absolute;
		bottom: var(--space-3);
		right: var(--space-3);
		font-size: var(--font-size-xs);
		color: var(--color-text-tertiary);
		background: var(--color-surface-elevated);
		padding: var(--space-1) var(--space-2);
		border-radius: var(--radius-sm);
		border: 1px solid var(--color-border-subtle);
	}

	.preview-container {
		flex: 1;
		position: relative;
		overflow: hidden;
	}

	.sandbox-frame {
		width: 100%;
		height: 100%;
		border: none;
		background: var(--color-surface);
		opacity: 0;
		transition: opacity var(--duration-fast) var(--ease-out);
	}

	.fixed-preview {
		overflow: auto;
		background: var(--color-surface-sunken);
	}
	.fixed-preview .sandbox-frame {
		margin-inline: auto;
		display: block;
	}
	.ic-header {
		flex-wrap: wrap;
	}
	.ic-header select {
		font: inherit;
		color: inherit;
		border: 1px solid var(--color-border-subtle);
		background: var(--color-surface);
		border-radius: var(--radius-sm);
		padding: var(--space-1);
	}
	.sandbox-frame.loaded {
		opacity: 1;
	}

	.loading-overlay {
		position: absolute;
		inset: 0;
		display: flex;
		align-items: center;
		justify-content: center;
		background: var(--color-surface);
		z-index: 1;
	}

	.shimmer-block {
		width: 60%;
		max-width: 400px;
		height: 200px;
		border-radius: var(--radius-md);
		background: linear-gradient(
			90deg,
			var(--color-surface-sunken) 25%,
			var(--color-surface-elevated) 50%,
			var(--color-surface-sunken) 75%
		);
		background-size: 200% 100%;
		animation: shimmer 1.5s ease-in-out infinite;
	}

	.crash-container {
		flex: 1;
		overflow: auto;
		padding: var(--space-4);
	}

	.crash-message {
		display: flex;
		align-items: flex-start;
		gap: var(--space-2);
		padding: var(--space-2) var(--space-3);
		background: var(--color-feedback-warning-bg);
		color: var(--color-feedback-warning-fg);
		border-radius: var(--radius-md);
		font-size: var(--font-size-sm);
		margin-bottom: var(--space-3);
		line-height: var(--line-height-normal);
	}

	.crash-message svg {
		flex-shrink: 0;
		margin-top: 2px;
	}

	.crash-source {
		margin: 0;
		padding: var(--space-3);
		font-family: var(--font-mono);
		font-size: var(--font-size-sm);
		line-height: var(--line-height-relaxed);
		color: var(--color-text-secondary);
		white-space: pre-wrap;
		word-break: break-word;
		background: var(--color-surface-sunken);
		border-radius: var(--radius-md);
	}

	.empty-container {
		flex: 1;
		display: flex;
		align-items: center;
		justify-content: center;
		color: var(--color-text-tertiary);
		font-size: var(--font-size-sm);
	}

	.empty-container p {
		margin: 0;
	}

	.copy-banner {
		display: flex;
		align-items: center;
		gap: var(--space-2);
		padding: var(--space-1) var(--space-3);
		background: var(--color-feedback-info-bg);
		color: var(--color-feedback-info-fg);
		font-size: var(--font-size-xs);
		border-bottom: 1px solid var(--color-border-subtle);
		flex-shrink: 0;
	}

	.copy-banner-text {
		flex: 1;
	}

	.copy-banner-btn {
		padding: var(--space-1) var(--space-2);
		border: none;
		border-radius: var(--radius-sm);
		font-size: var(--font-size-xs);
		font-family: var(--font-sans);
		cursor: pointer;
	}

	.copy-banner-btn.confirm {
		background: var(--color-accent-base);
		color: var(--color-accent-text);
	}

	.copy-banner-btn.dismiss {
		background: transparent;
		color: var(--color-text-secondary);
	}

	.copy-banner-btn:hover {
		opacity: 0.85;
	}

	.streaming-cursor {
		display: inline-block;
		width: 2px;
		height: 1em;
		background: var(--color-accent-base);
		vertical-align: text-bottom;
		animation: blink 1s step-end infinite;
	}

	.edit-btn {
		color: var(--color-accent-emphasis);
	}

	.edit-btn:hover {
		background: var(--color-accent-subtle-bg);
		color: var(--color-accent-base);
	}

	.edit-split-view {
		display: flex;
		flex: 1;
		overflow: hidden;
	}

	.edit-panel {
		flex: 1;
		overflow: hidden;
		border-right: 1px solid var(--color-border-subtle);
	}

	.preview-panel {
		flex: 1;
		overflow: hidden;
		display: flex;
		flex-direction: column;
	}

	.preview-panel .preview-container {
		flex: 1;
	}

	.editor-loading-fallback {
		display: flex;
		flex-direction: column;
		padding: var(--space-4);
		gap: var(--space-3);
		flex: 1;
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

	@keyframes blink {
		0%,
		100% {
			opacity: 1;
		}
		50% {
			opacity: 0;
		}
	}
</style>
