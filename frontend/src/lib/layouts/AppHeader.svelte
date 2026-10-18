<!-- Copyright 2026 Aleksandr Listopad -->
<!-- SPDX-License-Identifier: Apache-2.0 -->
<script lang="ts">
	interface Props {
		ontogglesidebar: () => void;
	}

	let { ontogglesidebar }: Props = $props();
</script>

<header class="app-header">
	<button class="header-toggle" onclick={ontogglesidebar} aria-label="Toggle navigation">
		<svg
			width="20"
			height="20"
			viewBox="0 0 24 24"
			fill="none"
			stroke="currentColor"
			stroke-width="2"
			stroke-linecap="round"
			stroke-linejoin="round"
		>
			<line x1="3" y1="12" x2="21" y2="12" />
			<line x1="3" y1="6" x2="21" y2="6" />
			<line x1="3" y1="18" x2="21" y2="18" />
		</svg>
	</button>

	<span class="header-title">Nyravio</span>

	<div class="header-spacer"></div>
</header>

<style>
	.app-header {
		display: flex;
		align-items: center;
		height: var(--space-12);
		padding: 0 var(--space-3);
		border-bottom: 1px solid var(--color-border-subtle);
		background-color: var(--color-surface);
		flex-shrink: 0;
		gap: var(--space-2);
	}

	.header-toggle {
		display: flex;
		align-items: center;
		justify-content: center;
		width: var(--space-10);
		height: var(--space-10);
		border-radius: var(--radius-md);
		border: none;
		background: none;
		color: var(--color-text-secondary);
		cursor: pointer;
		flex-shrink: 0;
	}
	.header-toggle:hover {
		background-color: var(--color-state-hover-bg);
		color: var(--color-text-primary);
	}

	.header-title {
		font-size: var(--font-size-sm);
		font-weight: var(--font-weight-medium);
		color: var(--color-text-primary);
	}

	.header-spacer {
		flex: 1;
	}
</style>
