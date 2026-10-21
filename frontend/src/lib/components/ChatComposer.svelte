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
	import { uploadStore } from '#lib/upload/store.svelte.ts';
	import { isImageType } from '#lib/upload/types.ts';
	import { errorStore } from '#lib/errors/store.svelte.ts';
	import AttachmentStrip from './AttachmentStrip.svelte';
	import { toast } from 'svelte-sonner';

	let {
		onsend,
		onstop,
		isStreaming = false,
		disabled = false,
		placeholder = 'Send a message...',
		prefill = ''
	}: {
		onsend: (content: string, fileIds?: string[]) => void;
		onstop?: () => void;
		isStreaming?: boolean;
		disabled?: boolean;
		placeholder?: string;
		prefill?: string;
	} = $props();

	let value = $state('');
	let textarea: HTMLTextAreaElement | undefined = $state(undefined);
	let fileInput: HTMLInputElement | undefined = $state(undefined);
	let composing = $state(false);
	let sendBtnEl: HTMLButtonElement | undefined = $state(undefined);

	$effect(() => {
		if (prefill && textarea) {
			value = prefill;
			resize();
			textarea.focus();
		}
	});

	function resize() {
		if (!textarea) return;
		textarea.style.height = 'auto';
		const vh = window.visualViewport?.height ?? window.innerHeight;
		const maxHeight = vh * 0.4;
		textarea.style.height = `${Math.min(textarea.scrollHeight, maxHeight)}px`;
	}

	function handleInput() {
		resize();
	}

	function handleKeydown(event: KeyboardEvent) {
		if (event.key === 'Enter' && !event.shiftKey && !composing && !event.isComposing) {
			event.preventDefault();
			send();
		}
	}

	function handlePaste(event: ClipboardEvent) {
		const dataItems = event.clipboardData?.items;
		if (!dataItems || dataItems.length === 0) return;

		const imageFiles: File[] = [];
		for (const item of dataItems) {
			if (item.kind === 'file') {
				const file = item.getAsFile();
				if (file && isImageType(file.type)) imageFiles.push(file);
			}
		}
		if (imageFiles.length === 0) return;

		event.preventDefault();
		const errors = uploadStore.addFiles(imageFiles);
		for (const error of errors) {
			toast.error(error);
		}
	}

	function openFilePicker() {
		fileInput?.click();
	}

	function handleFileSelect() {
		if (!fileInput?.files || fileInput.files.length === 0) return;
		const errors = uploadStore.addFiles(fileInput.files);
		for (const error of errors) {
			toast.error(error);
		}
		fileInput.value = '';
	}

	function shakeSendButton() {
		if (!sendBtnEl) return;
		sendBtnEl.classList.add('shake');
		setTimeout(() => sendBtnEl?.classList.remove('shake'), 200);
	}

	function send() {
		if (errorStore.isRateLimited) {
			shakeSendButton();
			return;
		}
		const trimmed = value.trim();
		if (!trimmed || isStreaming || disabled || uploadStore.hasPending) return;

		const fileIds = uploadStore.getReadyFileIds();
		onsend(trimmed, fileIds.length > 0 ? fileIds : undefined);
		value = '';
		uploadStore.clearAll();
		if (textarea) {
			textarea.style.height = 'auto';
			textarea.focus();
		}
	}

	function stop() {
		if (onstop) onstop();
	}

	const canSend = $derived(
		value.trim().length > 0 &&
			!isStreaming &&
			!disabled &&
			!uploadStore.hasPending &&
			!errorStore.isRateLimited
	);
</script>

<div class="composer" class:disabled role="region" aria-label="Message composer">
	<input
		bind:this={fileInput}
		type="file"
		multiple
		class="file-input-hidden"
		onchange={handleFileSelect}
		tabindex="-1"
		aria-hidden="true"
	/>

	{#if uploadStore.hasFiles}
		<AttachmentStrip
			files={uploadStore.files}
			onremove={(id) => uploadStore.removeFile(id)}
			onretry={(id) => uploadStore.retryFile(id)}
		/>
	{/if}

	<div class="composer-row">
		<div class="composer-input">
			<textarea
				bind:this={textarea}
				bind:value
				oninput={handleInput}
				onkeydown={handleKeydown}
				onpaste={handlePaste}
				oncompositionstart={() => (composing = true)}
				oncompositionend={() => (composing = false)}
				{placeholder}
				{disabled}
				rows="1"
				enterkeyhint="send"
				autocapitalize="sentences"
				aria-label="Message input"></textarea>
		</div>
		<div class="composer-actions">
			<button
				type="button"
				class="attach-btn"
				onclick={openFilePicker}
				disabled={isStreaming || disabled}
				aria-label="Attach files"
			>
				<svg
					width="18"
					height="18"
					viewBox="0 0 24 24"
					fill="none"
					stroke="currentColor"
					stroke-width="2"
					aria-hidden="true"
				>
					<path
						d="M21.44 11.05l-9.19 9.19a6 6 0 0 1-8.49-8.49l9.19-9.19a4 4 0 0 1 5.66 5.66l-9.2 9.19a2 2 0 0 1-2.83-2.83l8.49-8.48"
					/>
				</svg>
			</button>
			{#if isStreaming}
				<button type="button" class="stop-btn" onclick={stop} aria-label="Stop generating">
					<svg width="16" height="16" viewBox="0 0 24 24" fill="currentColor" aria-hidden="true">
						<rect x="6" y="6" width="12" height="12" rx="2" />
					</svg>
				</button>
			{:else}
				<button
					bind:this={sendBtnEl}
					type="button"
					class="send-btn"
					onclick={send}
					disabled={!canSend}
					aria-label="Send message"
				>
					<svg
						width="16"
						height="16"
						viewBox="0 0 24 24"
						fill="none"
						stroke="currentColor"
						stroke-width="2"
						aria-hidden="true"
					>
						<line x1="22" y1="2" x2="11" y2="13" />
						<polygon points="22 2 15 22 11 13 2 9 22 2" />
					</svg>
				</button>
			{/if}
		</div>
	</div>
</div>

<style>
	.composer {
		display: flex;
		flex-direction: column;
		border-top: 1px solid var(--color-border-subtle);
		background: var(--color-surface);
	}

	.composer.disabled {
		opacity: var(--opacity-disabled);
	}

	.composer-row {
		display: flex;
		align-items: flex-end;
		gap: var(--space-2);
		padding: var(--space-3) var(--space-4);
	}

	.composer-input {
		flex: 1;
		min-width: 0;
	}

	.file-input-hidden {
		position: absolute;
		width: 1px;
		height: 1px;
		overflow: hidden;
		clip: rect(0, 0, 0, 0);
		white-space: nowrap;
		border: 0;
	}

	textarea {
		width: 100%;
		min-height: var(--space-10);
		padding: var(--space-2_5) var(--space-3);
		border: 1px solid var(--color-border-default);
		border-radius: var(--radius-lg);
		background: var(--color-surface-elevated);
		color: var(--color-text-primary);
		font-family: var(--font-sans);
		font-size: var(--font-size-base);
		line-height: var(--line-height-normal);
		resize: none;
		overflow-y: auto;
		transition:
			border-color var(--duration-fast) var(--ease-out),
			box-shadow var(--duration-fast) var(--ease-out);
	}

	textarea::placeholder {
		color: var(--color-text-disabled);
	}

	textarea:focus {
		outline: none;
		border-color: var(--color-border-focus);
		box-shadow: 0 0 0 1px var(--color-border-focus);
	}

	.composer-actions {
		display: flex;
		align-items: center;
		gap: var(--space-1);
		flex-shrink: 0;
		padding-bottom: var(--space-0_5);
	}

	.attach-btn {
		display: flex;
		align-items: center;
		justify-content: center;
		width: var(--space-10);
		height: var(--space-10);
		border: none;
		border-radius: var(--radius-full);
		background: transparent;
		color: var(--color-text-secondary);
		cursor: pointer;
		transition:
			color var(--duration-fast) var(--ease-out),
			background-color var(--duration-fast) var(--ease-out);
	}

	.attach-btn:hover:not(:disabled) {
		color: var(--color-text-primary);
		background: var(--color-surface-sunken);
	}

	.attach-btn:disabled {
		opacity: var(--opacity-disabled);
		cursor: not-allowed;
	}

	.attach-btn:focus-visible {
		outline: 2px solid var(--color-border-focus);
		outline-offset: 2px;
	}

	.send-btn,
	.stop-btn {
		display: flex;
		align-items: center;
		justify-content: center;
		width: var(--space-10);
		height: var(--space-10);
		border: none;
		border-radius: var(--radius-full);
		cursor: pointer;
		transition:
			background-color var(--duration-fast) var(--ease-out),
			opacity var(--duration-fast) var(--ease-out);
	}

	.send-btn {
		background: var(--color-accent-base);
		color: var(--color-text-inverse);
	}

	.send-btn:hover:not(:disabled) {
		background: var(--color-accent-hover);
	}

	.send-btn:active:not(:disabled) {
		background: var(--color-accent-active);
	}

	.send-btn:disabled {
		opacity: var(--opacity-disabled);
		cursor: not-allowed;
	}

	.send-btn:focus-visible,
	.stop-btn:focus-visible {
		outline: 2px solid var(--color-border-focus);
		outline-offset: 2px;
	}

	.stop-btn {
		background: var(--color-interactive-destructive);
		color: var(--color-text-inverse);
	}

	.stop-btn:hover {
		background: var(--color-interactive-destructive-hover);
	}

	.stop-btn:active {
		background: var(--color-interactive-destructive-active);
	}

	.send-btn:global(.shake) {
		animation: shake 200ms var(--ease-out);
	}

	@keyframes shake {
		0%,
		100% {
			transform: translateX(0);
		}
		16.67% {
			transform: translateX(3px);
		}
		33.33% {
			transform: translateX(-3px);
		}
		50% {
			transform: translateX(3px);
		}
		66.67% {
			transform: translateX(-3px);
		}
		83.33% {
			transform: translateX(3px);
		}
	}

	@media (prefers-reduced-motion: reduce) {
		.send-btn:global(.shake) {
			animation: none;
		}
	}

	@media (max-width: 767px) {
		.composer-row {
			padding: var(--space-2) var(--space-3);
		}
	}
</style>
