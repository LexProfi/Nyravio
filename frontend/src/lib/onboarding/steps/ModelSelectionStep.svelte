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
	import { preferencesStore } from '#lib/stores/preferences.svelte.ts';
	import SetupNotice from './SetupNotice.svelte';
	import Button from '#lib/components/Button.svelte';

	let { oncontinue }: { oncontinue: () => void } = $props();

	let selectedId: string | null = $state(
		modelStore.selectedModelId ?? modelStore.defaultModel?.id ?? null
	);

	function selectModel(id: string) {
		selectedId = id;
		modelStore.selectModel(id);
	}

	function handleContinue() {
		if (selectedId && modelStore.models.some((model) => model.id === selectedId)) {
			modelStore.selectModel(selectedId);
			modelStore.setPersonalDefault(selectedId);
			void preferencesStore.update({ personalDefaultModelId: selectedId });
		}
		oncontinue();
	}
</script>

<div class="model-step">
	<h2 id="onboarding-title" class="step-title">
		{modelStore.canGenerate ? 'Choose your default model' : modelStore.guidance.title}
	</h2>
	{#if !modelStore.canGenerate}
		<SetupNotice />
	{:else}
		<p class="step-description">
			This is your personal default for new chats. You can change it in the model picker.
		</p>
		<div class="model-grid" role="radiogroup" aria-label="Available models">
			{#each modelStore.models as model (model.id)}
				<button
					class="model-card"
					class:selected={selectedId === model.id}
					role="radio"
					aria-checked={selectedId === model.id}
					onclick={() => selectModel(model.id)}
				>
					<span class="model-name">{model.displayName}</span>
					{#if model.defaultModel}
						<span class="model-default-badge">Default</span>
					{/if}
					{#if model.contextWindow}
						<span class="model-context">{Math.round(model.contextWindow / 1000)}K context</span>
					{/if}
				</button>
			{/each}
		</div>
	{/if}

	<div class="step-action">
		{#if modelStore.readiness === 'error'}
			<Button variant="primary" size="md" onclick={() => modelStore.loadModels()}>Try again</Button>
		{:else if modelStore.canGenerate}
			<Button variant="primary" size="md" onclick={handleContinue}>Continue</Button>
		{/if}
	</div>
</div>

<style>
	.model-step {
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

	.model-grid {
		display: flex;
		flex-direction: column;
		gap: var(--space-2);
		max-height: 240px;
		overflow-y: auto;
	}

	.model-card {
		display: flex;
		flex-wrap: wrap;
		align-items: center;
		gap: var(--space-2);
		padding: var(--space-3) var(--space-4);
		border: 1px solid var(--color-border-subtle);
		border-radius: var(--radius-lg);
		background: var(--color-surface);
		cursor: pointer;
		text-align: left;
		font-family: var(--font-sans);
		transition:
			border-color var(--duration-fast) var(--ease-out),
			background-color var(--duration-fast) var(--ease-out);
	}

	.model-card:hover {
		border-color: var(--color-border-default);
		background: var(--color-state-hover-bg);
	}

	.model-card.selected {
		border-color: var(--color-accent);
		background: var(--color-accent-subtle-bg);
	}

	.model-card:focus-visible {
		outline: 2px solid var(--color-border-focus);
		outline-offset: -2px;
	}

	.model-name {
		font-size: var(--font-size-sm);
		font-weight: var(--font-weight-medium);
		color: var(--color-text-primary);
	}

	.model-default-badge {
		font-size: var(--font-size-xs);
		color: var(--color-accent);
		background: var(--color-accent-subtle-bg);
		padding: var(--space-0_5) var(--space-1_5);
		border-radius: var(--radius-full);
	}

	.model-card.selected .model-default-badge {
		background: var(--color-surface);
	}

	.model-context {
		font-size: var(--font-size-xs);
		color: var(--color-text-tertiary);
		margin-left: auto;
	}

	.step-action {
		display: flex;
		justify-content: center;
		margin-top: auto;
	}

	@media (prefers-reduced-motion: reduce) {
		.model-card {
			transition: none;
		}
	}
</style>
