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
	let { modelName }: { modelName: string } = $props();
</script>

<div class="model-switch-divider" role="separator" aria-label="Model changed to {modelName}">
	<span class="divider-line"></span>
	<span class="divider-label">Model changed to {modelName}</span>
	<span class="divider-line"></span>
</div>

<style>
	.model-switch-divider {
		display: flex;
		align-items: center;
		gap: var(--space-3);
		padding: var(--space-1) 0;
	}

	.divider-line {
		flex: 1;
		height: 1px;
		background: var(--color-border-subtle);
	}

	.divider-label {
		font-size: var(--font-size-xs);
		color: var(--color-text-tertiary);
		white-space: nowrap;
		font-style: italic;
	}
</style>
