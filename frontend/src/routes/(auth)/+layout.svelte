<!-- Copyright 2026 Aleksandr Listopad -->
<!-- SPDX-License-Identifier: Apache-2.0 -->
<script lang="ts">
	import type { LayoutProps } from './$types';

	let { children }: LayoutProps = $props();
</script>

<div class="auth-layout">
	{@render children()}
</div>

<style>
	.auth-layout {
		display: flex;
		align-items: center;
		justify-content: center;
		min-height: 100vh;
		padding: var(--space-4);
		background-color: var(--color-bg);
	}
</style>
