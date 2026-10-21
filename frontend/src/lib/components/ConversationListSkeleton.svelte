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
	import Skeleton from './Skeleton.svelte';
</script>

<div class="skeleton-list" aria-hidden="true">
	<div class="skeleton-header">
		<Skeleton width="80px" height="10px" />
	</div>
	{#each [0, 1, 2, 3, 4, 5] as i (i)}
		<div class="skeleton-row" style:opacity={1 - i * 0.1}>
			<Skeleton width={`${60 + Math.random() * 30}%`} height="14px" rounded />
			<Skeleton width="28px" height="10px" />
		</div>
	{/each}
</div>

<style>
	.skeleton-list {
		display: flex;
		flex-direction: column;
		gap: var(--space-1);
		padding: var(--space-2) var(--space-1);
	}

	.skeleton-header {
		padding: var(--space-2) var(--space-3);
	}

	.skeleton-row {
		display: flex;
		align-items: center;
		justify-content: space-between;
		gap: var(--space-3);
		padding: var(--space-2_5) var(--space-3);
	}
</style>
