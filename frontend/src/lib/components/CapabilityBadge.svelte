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
	import type { UserFacingCapability } from '#lib/model/types.ts';

	let {
		capability,
		compact = false
	}: {
		capability: UserFacingCapability;
		compact?: boolean;
	} = $props();
</script>

<span class="badge" class:compact title={capability} aria-label={capability}>
	<svg
		width="12"
		height="12"
		viewBox="0 0 24 24"
		fill="none"
		stroke="currentColor"
		stroke-width="2"
		stroke-linecap="round"
		stroke-linejoin="round"
		aria-hidden="true"
	>
		{#if capability === 'Vision'}
			<path d="M1 12s4-8 11-8 11 8 11 8-4 8-11 8-11-8-11-8z" />
			<circle cx="12" cy="12" r="3" />
		{:else if capability === 'Tools'}
			<path
				d="M14.7 6.3a1 1 0 0 0 0 1.4l1.6 1.6a1 1 0 0 0 1.4 0l3.77-3.77a6 6 0 0 1-7.94 7.94l-6.91 6.91a2.12 2.12 0 0 1-3-3l6.91-6.91a6 6 0 0 1 7.94-7.94l-3.76 3.76z"
			/>
		{:else if capability === 'Web'}
			<circle cx="12" cy="12" r="10" />
			<line x1="2" y1="12" x2="22" y2="12" />
			<path
				d="M12 2a15.3 15.3 0 0 1 4 10 15.3 15.3 0 0 1-4 10 15.3 15.3 0 0 1-4-10 15.3 15.3 0 0 1 4-10z"
			/>
		{:else if capability === 'Code'}
			<polyline points="16 18 22 12 16 6" />
			<polyline points="8 6 2 12 8 18" />
		{:else if capability === 'Reasoning'}
			<path
				d="M9.5 2A6.5 6.5 0 0 0 3 8.5c0 2.53 1.45 4.72 3.56 5.79.39.2.64.59.64 1.03V17a1 1 0 0 0 1 1h7.6a1 1 0 0 0 1-1v-1.68c0-.44.25-.83.64-1.03A6.5 6.5 0 0 0 14.5 2h-5z"
			/>
			<line x1="8" y1="21" x2="16" y2="21" />
			<line x1="9" y1="24" x2="15" y2="24" />
		{:else if capability === 'Long context'}
			<path d="M14 2H6a2 2 0 0 0-2 2v16a2 2 0 0 0 2 2h12a2 2 0 0 0 2-2V8z" />
			<polyline points="14 2 14 8 20 8" />
			<line x1="16" y1="13" x2="8" y2="13" />
			<line x1="16" y1="17" x2="8" y2="17" />
		{:else if capability === 'Image gen'}
			<rect x="3" y="3" width="18" height="18" rx="2" ry="2" />
			<circle cx="8.5" cy="8.5" r="1.5" />
			<polyline points="21 15 16 10 5 21" />
		{:else if capability === 'Audio'}
			<path d="M12 1a3 3 0 0 0-3 3v8a3 3 0 0 0 6 0V4a3 3 0 0 0-3-3z" />
			<path d="M19 10v2a7 7 0 0 1-14 0v-2" />
			<line x1="12" y1="19" x2="12" y2="23" />
			<line x1="8" y1="23" x2="16" y2="23" />
		{/if}
	</svg>
	{#if !compact}
		<span class="badge-label">{capability}</span>
	{/if}
</span>

<style>
	.badge {
		display: inline-flex;
		align-items: center;
		gap: var(--space-1);
		padding: var(--space-0_5) var(--space-1_5);
		background: var(--color-surface-sunken);
		color: var(--color-text-tertiary);
		font-size: var(--font-size-xs);
		line-height: 1;
		border-radius: var(--radius-full);
		white-space: nowrap;
		flex-shrink: 0;
	}

	.badge.compact {
		padding: var(--space-0_5);
	}

	.badge-label {
		font-size: inherit;
	}
</style>
