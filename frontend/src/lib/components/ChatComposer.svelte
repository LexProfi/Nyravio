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
		onsend,
		onstop,
		isStreaming = false,
		disabled = false,
		placeholder = 'Send a message...',
		prefill = ''
	}: {
		onsend: (content: string) => void;
		onstop?: () => void;
		isStreaming?: boolean;
		disabled?: boolean;
		placeholder?: string;
		prefill?: string;
	} = $props();

	let value = $state('');
	let textarea: HTMLTextAreaElement | undefined = $state(undefined);
	let composing = $state(false);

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
		const maxHeight = window.innerHeight * 0.4;
		textarea.style.height = `${Math.min(textarea.scrollHeight, maxHeight)}px`;
	}

	function handleInput() {
		resize();
	}

	function handleKeydown(event: KeyboardEvent) {
		if (event.key === 'Enter' && !event.shiftKey && !composing) {
			event.preventDefault();
			send();
		}
	}

	function send() {
		const trimmed = value.trim();
		if (!trimmed || isStreaming || disabled) return;
		onsend(trimmed);
		value = '';
		if (textarea) {
			textarea.style.height = 'auto';
			textarea.focus();
		}
	}

	function stop() {
		if (onstop) onstop();
	}

	const canSend = $derived(value.trim().length > 0 && !isStreaming && !disabled);
</script>

<div class="composer" class:disabled>
	<div class="composer-input">
		<textarea
			bind:this={textarea}
			bind:value
			oninput={handleInput}
			onkeydown={handleKeydown}
			oncompositionstart={() => (composing = true)}
			oncompositionend={() => (composing = false)}
			{placeholder}
			{disabled}
			rows="1"
			aria-label="Message input"></textarea>
	</div>
	<div class="composer-actions">
		{#if isStreaming}
			<button type="button" class="stop-btn" onclick={stop} aria-label="Stop generating">
				<svg width="16" height="16" viewBox="0 0 24 24" fill="currentColor" aria-hidden="true">
					<rect x="6" y="6" width="12" height="12" rx="2" />
				</svg>
			</button>
		{:else}
			<button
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

<style>
	.composer {
		display: flex;
		align-items: flex-end;
		gap: var(--space-2);
		padding: var(--space-3) var(--space-4);
		border-top: 1px solid var(--color-border-subtle);
		background: var(--color-surface);
	}

	.composer.disabled {
		opacity: var(--opacity-disabled);
		pointer-events: none;
	}

	.composer-input {
		flex: 1;
		min-width: 0;
	}

	textarea {
		width: 100%;
		min-height: var(--space-10);
		max-height: 40vh;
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
		flex-shrink: 0;
		padding-bottom: var(--space-0_5);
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

	@media (max-width: 767px) {
		.composer {
			padding: var(--space-2) var(--space-3);
		}
	}
</style>
