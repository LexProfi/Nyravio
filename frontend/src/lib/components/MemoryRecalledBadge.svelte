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
	let { count = 0 }: { count: number } = $props();
</script>

{#if count > 0}
	<span
		class="memory-recalled-badge"
		title={`${count} memory fact${count !== 1 ? 's' : ''} used for this response`}
		aria-label={`Memory used: ${count} fact${count !== 1 ? 's' : ''}`}
	>
		<svg class="badge-icon" viewBox="0 0 16 16" width="12" height="12" aria-hidden="true">
			<path
				fill="currentColor"
				d="M8 1a2 2 0 0 1 2 2v1h1a2 2 0 0 1 2 2v1a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2V6a2 2 0 0 1 2-2h1V3a2 2 0 0 1 2-2zM6 12h4v1.5a.5.5 0 0 1-.5.5h-3a.5.5 0 0 1-.5-.5V12zm-1-1h6a1 1 0 0 0 1-1H4a1 1 0 0 0 1 1z"
			/>
		</svg>
		Memory used
	</span>
{/if}

<style>
	.memory-recalled-badge {
		display: inline-flex;
		align-items: center;
		gap: var(--space-0_5);
		padding: var(--space-0_5) var(--space-1_5);
		border-radius: var(--radius-sm);
		background: var(--color-accent-subtle);
		color: var(--color-accent-default);
		font-size: var(--font-size-xs);
		font-weight: var(--font-weight-medium);
		white-space: nowrap;
	}

	.badge-icon {
		flex-shrink: 0;
	}
</style>
