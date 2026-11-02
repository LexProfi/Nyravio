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
</script>

<div class="welcome-step">
	<div class="welcome-icon">
		<svg
			width="48"
			height="48"
			viewBox="0 0 24 24"
			fill="none"
			stroke="currentColor"
			stroke-width="1.5"
			stroke-linecap="round"
			stroke-linejoin="round"
			aria-hidden="true"
		>
			<path d="M12 2L2 7l10 5 10-5-10-5Z" />
			<path d="M2 17l10 5 10-5" />
			<path d="M2 12l10 5 10-5" />
		</svg>
	</div>

	<h2 id="onboarding-title" class="welcome-title">Welcome to Nyravio</h2>

	<p class="welcome-description">
		Your AI workspace for conversations, research, and knowledge management. Let's set up your
		workspace so you can start chatting right away.
	</p>

	<div class="welcome-action">
		<Button variant="primary" size="md" onclick={oncontinue}>Get started</Button>
	</div>
</div>

<style>
	.welcome-step {
		display: flex;
		flex-direction: column;
		align-items: center;
		text-align: center;
		gap: var(--space-4);
		padding: var(--space-4) 0;
	}

	.welcome-icon {
		color: var(--color-accent);
		margin-bottom: var(--space-2);
	}

	.welcome-title {
		font-size: var(--font-size-2xl);
		font-weight: var(--font-weight-semibold);
		color: var(--color-text-primary);
		margin: 0;
		letter-spacing: var(--tracking-tighter);
	}

	.welcome-description {
		font-size: var(--font-size-base);
		color: var(--color-text-secondary);
		line-height: var(--leading-relaxed);
		max-width: 380px;
		margin: 0;
	}

	.welcome-action {
		margin-top: var(--space-4);
	}
</style>
