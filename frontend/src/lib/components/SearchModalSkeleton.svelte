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

<div class="search-skeleton" aria-hidden="true">
	<!-- eslint-disable-next-line @typescript-eslint/no-unused-vars -->
	{#each { length: 4 } as _, i (i)}
		<div class="skeleton-row">
			<Skeleton width="55%" height="14px" />
			<Skeleton width="90%" height="11px" />
			<Skeleton width="35%" height="11px" />
		</div>
	{/each}
</div>

<style>
	.search-skeleton {
		display: flex;
		flex-direction: column;
		gap: var(--space-3);
		padding: var(--space-3) var(--space-4);
	}

	.skeleton-row {
		display: flex;
		flex-direction: column;
		gap: var(--space-1_5);
		padding: var(--space-2) 0;
	}
</style>
