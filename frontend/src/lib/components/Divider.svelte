<!-- Copyright 2026 Aleksandr Listopad -->
<!-- SPDX-License-Identifier: Apache-2.0 -->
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
