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

	let { oncontinue }: { oncontinue: () => void } = $props();

	const concepts = [
		{
			id: 'conversations',
			title: 'Conversations',
			description: 'Chat with AI models, attach files, and get streaming responses.',
			icon: 'M21 15a2 2 0 0 1-2 2H7l-4 4V5a2 2 0 0 1 2-2h14a2 2 0 0 1 2 2z'
		},
		{
			id: 'projects',
			title: 'Projects',
			description: 'Organize work into collaborative spaces with shared context.',
			icon: 'M20 20a2 2 0 0 0 2-2V8a2 2 0 0 0-2-2h-7.9a2 2 0 0 1-1.69-.9L9.6 3.9A2 2 0 0 0 7.93 3H4a2 2 0 0 0-2 2v13a2 2 0 0 0 2 2Z'
		},
		{
			id: 'memory',
			title: 'Memory',
			description: 'The workspace remembers context across conversations.',
			icon: 'M12 2a4 4 0 0 0-4 4v1H6a2 2 0 0 0-2 2v10a2 2 0 0 0 2 2h12a2 2 0 0 0 2-2V9a2 2 0 0 0-2-2h-2V6a4 4 0 0 0-4-4z'
		},
		{
			id: 'tools',
			title: 'Tools',
			description: 'AI can use tools to search, calculate, and take actions.',
			icon: 'M14.7 6.3a1 1 0 0 0 0 1.4l1.6 1.6a1 1 0 0 0 1.4 0l3.77-3.77a6 6 0 0 1-7.94 7.94l-6.91 6.91a2.12 2.12 0 0 1-3-3l6.91-6.91a6 6 0 0 1 7.94-7.94l-3.76 3.76z'
		}
	];
</script>

<div class="concepts-step">
	<h2 id="onboarding-title" class="step-title">Key concepts</h2>
	<p class="step-description">Here's what you can do with Nyravio.</p>

	<div class="concepts-grid">
		{#each concepts as concept (concept.id)}
			<div class="concept-card">
				<div class="concept-icon">
					<svg
						width="24"
						height="24"
						viewBox="0 0 24 24"
						fill="none"
						stroke="currentColor"
						stroke-width="1.5"
						stroke-linecap="round"
						stroke-linejoin="round"
						aria-hidden="true"
					>
						<path d={concept.icon} />
					</svg>
				</div>
				<div class="concept-text">
					<h3 class="concept-title">{concept.title}</h3>
					<p class="concept-desc">{concept.description}</p>
				</div>
			</div>
		{/each}
	</div>

	<div class="step-action">
		<Button variant="primary" size="md" onclick={oncontinue}>Continue</Button>
	</div>
</div>

<style>
	.concepts-step {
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

	.concepts-grid {
		display: grid;
		grid-template-columns: repeat(2, 1fr);
		gap: var(--space-3);
	}

	.concept-card {
		display: flex;
		gap: var(--space-3);
		padding: var(--space-4);
		background: var(--color-surface);
		border: 1px solid var(--color-border-subtle);
		border-radius: var(--radius-lg);
	}

	.concept-icon {
		color: var(--color-accent);
		flex-shrink: 0;
		margin-top: var(--space-0_5);
	}

	.concept-text {
		display: flex;
		flex-direction: column;
		gap: var(--space-1);
	}

	.concept-title {
		font-size: var(--font-size-sm);
		font-weight: var(--font-weight-semibold);
		color: var(--color-text-primary);
		margin: 0;
	}

	.concept-desc {
		font-size: var(--font-size-xs);
		color: var(--color-text-tertiary);
		line-height: var(--leading-relaxed);
		margin: 0;
	}

	.step-action {
		display: flex;
		justify-content: center;
		margin-top: auto;
	}
	@media (max-width: 480px) {
		.concepts-step {
			gap: var(--space-3);
		}
		.concept-text {
			gap: var(--space-0_5);
		}
		.concept-card {
			padding: var(--space-1_5) var(--space-3);
		}
		.concepts-grid {
			grid-template-columns: 1fr;
			gap: var(--space-2);
		}
	}
</style>
