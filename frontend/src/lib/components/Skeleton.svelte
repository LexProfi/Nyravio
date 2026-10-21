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
		width = '100%',
		height = '1em',
		rounded = false,
		circle = false
	}: {
		width?: string;
		height?: string;
		rounded?: boolean;
		circle?: boolean;
	} = $props();
</script>

<div
	class="skeleton"
	class:rounded
	class:circle
	style:width
	style:height
	aria-hidden="true"
></div>

<style>
	.skeleton {
		background: var(--color-surface-sunken);
		border-radius: var(--radius-sm);
		position: relative;
		overflow: hidden;
	}

	.skeleton.rounded {
		border-radius: var(--radius-md);
	}

	.skeleton.circle {
		border-radius: var(--radius-full);
	}

	.skeleton::after {
		content: '';
		position: absolute;
		inset: 0;
		background: linear-gradient(
			90deg,
			transparent 0%,
			oklch(from var(--color-surface) l c h / 0.4) 50%,
			transparent 100%
		);
		animation: shimmer 1.5s ease-in-out infinite;
	}

	@keyframes shimmer {
		0% {
			transform: translateX(-100%);
		}
		100% {
			transform: translateX(100%);
		}
	}

	@media (prefers-reduced-motion: reduce) {
		.skeleton::after {
			animation: none;
		}
	}
</style>
