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

<div class="message-skeleton" aria-hidden="true">
	<div class="message-row user">
		<div class="avatar-col">
			<Skeleton width="var(--space-8)" height="var(--space-8)" circle />
		</div>
		<div class="content-col">
			<Skeleton width="120px" height="12px" />
			<Skeleton width="70%" height="14px" rounded />
		</div>
	</div>
	<div class="message-row assistant">
		<div class="avatar-col">
			<Skeleton width="var(--space-8)" height="var(--space-8)" circle />
		</div>
		<div class="content-col">
			<Skeleton width="100px" height="12px" />
			<Skeleton width="90%" height="14px" rounded />
			<Skeleton width="60%" height="14px" rounded />
			<Skeleton width="45%" height="14px" rounded />
		</div>
	</div>
</div>

<style>
	.message-skeleton {
		display: flex;
		flex-direction: column;
		gap: var(--space-6);
		padding: var(--space-6) var(--space-4);
		max-width: 768px;
		margin: 0 auto;
	}

	.message-row {
		display: flex;
		gap: var(--space-3);
	}

	.avatar-col {
		flex-shrink: 0;
	}

	.content-col {
		display: flex;
		flex-direction: column;
		gap: var(--space-2);
		flex: 1;
		min-width: 0;
	}
</style>
