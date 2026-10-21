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
	import Button from '#lib/components/Button.svelte';

	let { onsend }: { onsend: (content: string) => void } = $props();

	let message = $state('Hello! Tell me about yourself and what you can help me with.');

	function handleSend() {
		const trimmed = message.trim();
		if (trimmed) {
			onsend(trimmed);
		}
	}
</script>

<div class="first-conversation-step">
	<h2 id="onboarding-title" class="step-title">Start your first conversation</h2>
	<p class="step-description">
		Send a message to begin. You can edit the prompt below or write your own.
	</p>

	<div class="message-area">
		<textarea
			class="message-input"
			bind:value={message}
			rows={3}
			aria-label="Your first message"
		></textarea>
	</div>

	<div class="step-action">
		<Button variant="primary" size="md" onclick={handleSend} disabled={!message.trim()}>
			Send message
		</Button>
	</div>
</div>

<style>
	.first-conversation-step {
		display: flex;
		flex-direction: column;
		gap: var(--space-4);
	}

	.step-title {
		font-size: var(--font-size-lg);
		font-weight: var(--font-weight-semibold);
		color: var(--color-text-primary);
		margin: 0;
	}

	.step-description {
		font-size: var(--font-size-sm);
		color: var(--color-text-tertiary);
		margin: 0;
	}

	.message-area {
		margin-top: var(--space-2);
	}

	.message-input {
		width: 100%;
		padding: var(--space-3) var(--space-4);
		border: 1px solid var(--color-border-default);
		border-radius: var(--radius-lg);
		background-color: var(--color-surface);
		color: var(--color-text-primary);
		font-family: var(--font-sans);
		font-size: var(--font-size-sm);
		line-height: var(--leading-relaxed);
		resize: vertical;
		min-height: var(--space-20);
	}

	.message-input:focus {
		outline: none;
		border-color: var(--color-border-focus);
		box-shadow: 0 0 0 1px var(--color-border-focus);
	}

	.step-action {
		display: flex;
		justify-content: center;
	}
</style>
