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
	interface Props {
		size?: 'xs' | 'sm' | 'md' | 'lg';
	}

	const SIZES = { xs: 14, sm: 16, md: 20, lg: 32 } as const;

	let { size = 'md' }: Props = $props();
	const px = $derived(SIZES[size]);
</script>

<svg
	width={px}
	height={px}
	viewBox="0 0 24 24"
	fill="none"
	class="spinner"
	role="status"
	aria-label="Loading"
>
	<circle cx="12" cy="12" r="10" stroke="currentColor" stroke-width="2" opacity="0.2" />
	<path d="M12 2a10 10 0 0 1 10 10" stroke="currentColor" stroke-width="2" stroke-linecap="round" />
</svg>

<style>
	.spinner {
		color: var(--color-accent);
		animation: spin 800ms var(--ease-linear) infinite;
	}

	@keyframes spin {
		to {
			transform: rotate(360deg);
		}
	}

	@media (prefers-reduced-motion: reduce) {
		.spinner {
			animation: none;
		}
	}
</style>
