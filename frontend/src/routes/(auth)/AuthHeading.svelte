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
	let { title }: { title: string } = $props();
</script>

<h1>
	<svg width="32" height="32" viewBox="0 0 32 32" aria-hidden="true">
		<rect width="32" height="32" rx="7" fill="var(--color-accent-emphasis)" />
		<path
			d="M10 22V10l12 12V10"
			stroke="#fff"
			stroke-width="2.5"
			stroke-linecap="round"
			stroke-linejoin="round"
			fill="none"
		/>
	</svg>
	<span>{title}</span>
</h1>

<style>
	h1 {
		display: flex;
		justify-content: center;
		align-items: center;
		gap: var(--space-3);
		font-size: min(var(--font-size-2xl), 6.5vw);
		font-weight: var(--font-weight-bold);
		color: var(--color-text-primary);
		margin: 0;
		letter-spacing: -0.03em;
	}
	svg {
		flex: none;
	}
</style>
