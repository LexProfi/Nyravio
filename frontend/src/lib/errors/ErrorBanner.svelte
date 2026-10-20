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
	import { slide } from 'svelte/transition';
	import { errorStore } from './store.svelte.ts';
	import { reducedMotionStore } from '#lib/stores/reducedMotion.svelte.ts';
	import type { BannerType } from './types.ts';

	const reducedMotion = $derived(reducedMotionStore.active);

	const banner = $derived(errorStore.activeBanner);

	let countdownText = $state('');
	let countdownTimerId: ReturnType<typeof setInterval> | null = null;

	$effect(() => {
		if (countdownTimerId !== null) {
			clearInterval(countdownTimerId);
			countdownTimerId = null;
		}

		if (banner?.type === 'rate-limit' && errorStore.rateLimitExpiresAt) {
			updateCountdown();
			countdownTimerId = setInterval(updateCountdown, 1000);
		}

		return () => {
			if (countdownTimerId !== null) {
				clearInterval(countdownTimerId);
				countdownTimerId = null;
			}
		};
	});

	function updateCountdown() {
		const expiresAt = errorStore.rateLimitExpiresAt;
		if (!expiresAt) {
			countdownText = '';
			return;
		}
		const remaining = Math.max(0, expiresAt - Date.now());
		const totalSeconds = Math.ceil(remaining / 1000);
		if (totalSeconds <= 0) {
			countdownText = '';
			return;
		}
		if (totalSeconds < 60) {
			countdownText = `Try again in ${totalSeconds}s`;
		} else {
			const minutes = Math.floor(totalSeconds / 60);
			const seconds = totalSeconds % 60;
			countdownText =
				seconds > 0 ? `Try again in ${minutes}m ${seconds}s` : `Try again in ${minutes}m`;
		}
	}

	function variantClass(type: BannerType): string {
		switch (type) {
			case 'offline':
			case 'server-unreachable':
				return 'banner-warning';
			case 'rate-limit':
				return 'banner-warning';
			case 'maintenance':
				return 'banner-info';
			case 'back-online':
				return 'banner-success';
		}
	}

	function ariaLive(type: BannerType): 'assertive' | 'polite' {
		return type === 'offline' || type === 'server-unreachable' ? 'assertive' : 'polite';
	}
</script>

{#if banner}
	<div
		class="error-banner {variantClass(banner.type)}"
		role={banner.type === 'offline' || banner.type === 'server-unreachable' ? 'alert' : 'status'}
		aria-live={ariaLive(banner.type)}
		transition:slide={{ duration: reducedMotion ? 0 : 200 }}
	>
		<span class="banner-message">
			{#if banner.type === 'rate-limit' && countdownText}
				{countdownText}
			{:else}
				{banner.message}
			{/if}
		</span>
		{#if banner.dismissible}
			<button
				type="button"
				class="banner-dismiss"
				onclick={() => errorStore.dismissBanner()}
				aria-label="Dismiss"
			>
				<svg
					width="16"
					height="16"
					viewBox="0 0 24 24"
					fill="none"
					stroke="currentColor"
					stroke-width="2"
					stroke-linecap="round"
					stroke-linejoin="round"
					aria-hidden="true"
				>
					<line x1="18" y1="6" x2="6" y2="18" />
					<line x1="6" y1="6" x2="18" y2="18" />
				</svg>
			</button>
		{/if}
	</div>
{/if}

<style>
	.error-banner {
		display: flex;
		align-items: center;
		justify-content: center;
		gap: var(--space-3);
		padding: var(--space-2) var(--space-4);
		flex-shrink: 0;
	}

	.banner-warning {
		background-color: var(--color-feedback-warning-bg);
		color: var(--color-feedback-warning-fg);
		border-bottom: 1px solid var(--color-feedback-warning-border);
	}

	.banner-info {
		background-color: var(--color-feedback-info-bg);
		color: var(--color-feedback-info-fg);
		border-bottom: 1px solid var(--color-feedback-info-border);
	}

	.banner-success {
		background-color: var(--color-feedback-success-bg);
		color: var(--color-feedback-success-fg);
		border-bottom: 1px solid var(--color-feedback-success-border);
	}

	.banner-message {
		font-size: var(--font-size-sm);
		font-weight: var(--font-weight-medium);
		line-height: var(--line-height-tight);
		text-align: center;
	}

	.banner-dismiss {
		display: flex;
		align-items: center;
		justify-content: center;
		width: var(--space-6);
		height: var(--space-6);
		border: none;
		background: none;
		color: inherit;
		cursor: pointer;
		border-radius: var(--radius-sm);
		transition:
			opacity var(--duration-fast) var(--ease-out),
			background-color var(--duration-fast) var(--ease-out);
	}

	.banner-dismiss:hover {
		background-color: var(--color-state-hover-bg);
	}

	.banner-dismiss:focus-visible {
		outline: 2px solid var(--color-border-focus);
		outline-offset: -2px;
	}

	@media (prefers-reduced-motion: reduce) {
		.banner-dismiss {
			transition: none;
		}
	}
</style>
