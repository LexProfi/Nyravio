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
		label?: string;
	}

	let { label }: Props = $props();
</script>

{#if label}
	<div class="divider-with-label" role="separator">
		<span class="divider-line"></span>
		<span class="divider-label">{label}</span>
		<span class="divider-line"></span>
	</div>
{:else}
	<hr class="divider" />
{/if}

<style>
	.divider {
		border: none;
		border-top: 1px solid var(--color-border-subtle);
		margin: 0;
	}

	.divider-with-label {
		display: flex;
		align-items: center;
		gap: var(--space-3);
	}

	.divider-line {
		flex: 1;
		height: 1px;
		background-color: var(--color-border-subtle);
	}

	.divider-label {
		font-size: var(--font-size-xs);
		color: var(--color-text-tertiary);
		text-transform: uppercase;
		letter-spacing: 0.05em;
		white-space: nowrap;
	}
</style>
