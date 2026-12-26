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
	import { modelStore } from '#lib/model/store.svelte.ts';
	import { onboardingStore } from '../store.svelte.ts';
	import SetupNotice from './SetupNotice.svelte';
	import Button from '#lib/components/Button.svelte';

	const action = $derived(modelStore.guidance);
	let {
		onsend,
		onsetup
	}: { onsetup?: (section: 'providers' | 'models') => void; onsend: (content: string) => void } =
		$props();

	let message = $state('Hello! Tell me about yourself and what you can help me with.');

	function handleSend() {
		const trimmed = message.trim();
		if (trimmed) {
			onsend(trimmed);
		}
	}
</script>

<div class="first-conversation-step">
	<h2 id="onboarding-title" class="step-title">{action.title}</h2>
	{#if !modelStore.canGenerate}
		<p class="step-description">You can skip this step and continue to your workspace.</p>
		<SetupNotice />
	{:else}
		<p class="step-description">{action.message}</p>
		<div class="message-area">
			<textarea class="message-input" bind:value={message} rows={3} aria-label="Your first message"
			></textarea>
		</div>
	{/if}
	<div class="step-action">
		{#if modelStore.canGenerate}
			<Button variant="primary" size="md" onclick={handleSend} disabled={!message.trim()}
				>{action.action}</Button
			>
		{:else if modelStore.readiness === 'error'}
			<Button variant="primary" size="md" onclick={() => modelStore.loadModels()}
				>{action.action}</Button
			>
		{:else if action.action}
			<Button
				variant="primary"
				size="md"
				onclick={() => {
					const section = action.section;
					onboardingStore.completeOnboarding();
					if (section) onsetup?.(section);
				}}>{action.action}</Button
			>
		{/if}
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
		margin-top: auto;
		display: flex;
		justify-content: center;
	}
</style>
