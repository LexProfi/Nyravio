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
	import { fade, fly } from 'svelte/transition';
	import { reducedMotionStore } from '#lib/stores/reducedMotion.svelte.ts';
	import { onboardingStore } from './store.svelte.ts';
	import Button from '#lib/components/Button.svelte';
	import WelcomeStep from './steps/WelcomeStep.svelte';
	import ConnectProviderStep from './steps/ConnectProviderStep.svelte';
	import RegisterModelStep from './steps/RegisterModelStep.svelte';
	import ModelSelectionStep from './steps/ModelSelectionStep.svelte';
	import ThemeStep from './steps/ThemeStep.svelte';
	import KeyConceptsStep from './steps/KeyConceptsStep.svelte';
	import FirstConversationStep from './steps/FirstConversationStep.svelte';

	let {
		onsetup,
		onsendmessage
	}: {
		onsetup?: (section: 'providers' | 'models') => void;
		onsendmessage?: (content: string) => void;
	} = $props();

	let panelRef: HTMLDivElement | undefined = $state(undefined);

	const transitionDuration = $derived(reducedMotionStore.active ? 0 : 200);

	const progressWidth = $derived(
		(onboardingStore.progress.current / onboardingStore.progress.total) * 100
	);
	const isFirstStep = $derived(onboardingStore.progress.current === 1);
	const isLastStep = $derived(onboardingStore.progress.current === onboardingStore.progress.total);

	$effect(() => {
		if (!onboardingStore.isActive) return;
		function handleKeydown(e: KeyboardEvent) {
			if (e.key === 'Escape') {
				onboardingStore.skipAll();
				return;
			}
			if (e.key === 'Tab' && panelRef) {
				const focusable = panelRef.querySelectorAll<HTMLElement>(
					'button, [href], input, select, textarea, [tabindex]:not([tabindex="-1"])'
				);
				if (focusable.length === 0) return;
				const first = focusable[0];
				const last = focusable[focusable.length - 1];
				if (e.shiftKey && document.activeElement === first) {
					e.preventDefault();
					last.focus();
				} else if (!e.shiftKey && document.activeElement === last) {
					e.preventDefault();
					first.focus();
				}
			}
		}
		document.addEventListener('keydown', handleKeydown);
		return () => document.removeEventListener('keydown', handleKeydown);
	});

	function handleStepComplete() {
		onboardingStore.completeStep(onboardingStore.currentStep);
		onboardingStore.nextStep();
	}

	function handleFirstConversation(content: string) {
		onboardingStore.completeOnboarding();
		onsendmessage?.(content);
	}
</script>

{#if onboardingStore.isActive}
	<div
		class="wizard-backdrop"
		onclick={() => onboardingStore.skipAll()}
		role="presentation"
		transition:fade={{ duration: transitionDuration }}
	></div>
	<div
		class="wizard-panel"
		role="dialog"
		aria-modal="true"
		aria-labelledby="onboarding-title"
		bind:this={panelRef}
		transition:fly={{ y: 16, duration: transitionDuration }}
	>
		<div class="progress-bar">
			<div class="progress-fill" style:width="{progressWidth}%"></div>
		</div>

		{#key onboardingStore.currentStep}
			<div class="wizard-content">
				<div class="step-wrapper" class:animate={!reducedMotionStore.active}>
					{#if onboardingStore.currentStep === 'welcome'}
						<WelcomeStep oncontinue={handleStepComplete} />
					{:else if onboardingStore.currentStep === 'connect-provider'}
						<ConnectProviderStep oncontinue={handleStepComplete} />
					{:else if onboardingStore.currentStep === 'register-model'}
						<RegisterModelStep oncontinue={handleStepComplete} />
					{:else if onboardingStore.currentStep === 'model-selection'}
						<ModelSelectionStep oncontinue={handleStepComplete} />
					{:else if onboardingStore.currentStep === 'theme'}
						<ThemeStep oncontinue={handleStepComplete} />
					{:else if onboardingStore.currentStep === 'key-concepts'}
						<KeyConceptsStep oncontinue={handleStepComplete} />
					{:else if onboardingStore.currentStep === 'first-conversation'}
						<FirstConversationStep onsend={handleFirstConversation} {onsetup} />
					{/if}
				</div>
			</div>
		{/key}

		<div class="wizard-footer">
			<div class="footer-left">
				{#if !isFirstStep}
					<Button variant="secondary" size="sm" onclick={onboardingStore.previousStep}>Back</Button>
				{/if}
			</div>
			<span class="step-indicator" aria-live="polite">
				{onboardingStore.progress.current} of {onboardingStore.progress.total}
			</span>
			<div class="footer-right">
				{#if !isLastStep}
					<Button variant="secondary" size="sm" onclick={onboardingStore.skipStep}>Skip</Button>
				{:else}
					<Button variant="secondary" size="sm" onclick={() => onboardingStore.skipAll()}>
						Skip
					</Button>
				{/if}
			</div>
		</div>
	</div>
{/if}

<style>
	.wizard-backdrop {
		position: fixed;
		inset: 0;
		background-color: var(--color-overlay);
		z-index: var(--z-modal);
		backdrop-filter: blur(var(--blur-sm));
	}

	.wizard-panel {
		position: fixed;
		top: 50%;
		left: 50%;
		transform: translate(-50%, -50%);
		width: calc(100% - var(--space-8));
		max-width: 560px;
		/* Allow space for the two-row card grids. Longer forms scroll inside the frame. */
		block-size: min(33rem, calc(100dvh - 2 * var(--space-4)));
		background: var(--color-surface-elevated);
		border-radius: var(--radius-xl);
		box-shadow: var(--shadow-xl);
		z-index: calc(var(--z-modal) + 1);
		display: flex;
		flex-direction: column;
		overflow: hidden;
	}

	.progress-bar {
		height: 3px;
		background: var(--color-border-subtle);
		flex-shrink: 0;
	}

	.progress-fill {
		height: 100%;
		background: var(--color-accent);
		transition: width var(--duration-normal) var(--ease-out);
		border-radius: 0 2px 2px 0;
	}

	.wizard-content {
		flex: 1;
		overflow-y: auto;
		padding: var(--space-8) var(--space-8) var(--space-4);
		position: relative;
		min-height: 0;
		overflow-wrap: anywhere;
	}

	.step-wrapper {
		min-height: 100%;
		display: flex;
		flex-direction: column;
	}

	.step-wrapper > :global(div) {
		flex: 1;
		min-width: 0;
	}
	.animate {
		animation: step-in var(--duration-normal) var(--ease-out);
	}
	@keyframes step-in {
		from {
			opacity: 0.8;
		}
	}

	.wizard-footer {
		display: flex;
		align-items: center;
		justify-content: space-between;
		padding: var(--space-4) var(--space-8) var(--space-6);
		flex-shrink: 0;
	}

	.footer-left,
	.footer-right {
		min-width: 64px;
	}

	.footer-right {
		display: flex;
		justify-content: flex-end;
	}

	.step-indicator {
		font-size: var(--font-size-xs);
		color: var(--color-text-tertiary);
	}

	@media (prefers-reduced-motion: reduce) {
		.progress-fill {
			transition: none;
		}
	}

	@media (max-width: 480px) {
		.wizard-panel {
			block-size: min(36rem, calc(100dvh - 2 * var(--space-4)));
		}

		.wizard-content {
			padding: var(--space-6) var(--space-5) var(--space-3);
		}

		.wizard-footer {
			padding: var(--space-3) var(--space-5) var(--space-5);
		}
	}
</style>
