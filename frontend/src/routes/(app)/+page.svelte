<!-- Copyright 2026 Aleksandr Listopad -->
<!-- SPDX-License-Identifier: Apache-2.0 -->
<script lang="ts">
	import { authService } from '#lib/auth/service.svelte.ts';
</script>

<div class="landing">
	<div class="landing-content">
		<h2 class="landing-greeting">
			{#if authService.user}
				Welcome, {authService.user.displayName}
			{:else}
				Welcome to Nyravio
			{/if}
		</h2>
		<p class="landing-hint">Start a new conversation to begin.</p>
	</div>
</div>

<style>
	.landing {
		display: flex;
		align-items: center;
		justify-content: center;
		height: 100%;
		padding: var(--space-4);
	}

	.landing-content {
		text-align: center;
		max-width: 400px;
	}

	.landing-greeting {
		font-size: var(--font-size-xl);
		font-weight: var(--font-weight-semibold);
		color: var(--color-text-primary);
		margin: 0;
	}

	.landing-hint {
		font-size: var(--font-size-sm);
		color: var(--color-text-tertiary);
		margin: var(--space-3) 0 0;
	}
</style>
