<!-- Copyright 2026 Aleksandr Listopad -->
<!-- SPDX-License-Identifier: Apache-2.0 -->
<script lang="ts">
	import Sidebar from '#lib/layouts/Sidebar.svelte';
	import AppHeader from '#lib/layouts/AppHeader.svelte';
	import { breakpointStore } from '#lib/stores/breakpoint.svelte.ts';
	import type { LayoutProps } from './$types';

	let { children }: LayoutProps = $props();
	let sidebarOpen = $state(false);

	const showHeader = $derived(!breakpointStore.hasPersistentSidebar);

	function toggleSidebar() {
		sidebarOpen = !sidebarOpen;
	}

	function closeSidebar() {
		sidebarOpen = false;
	}
</script>

<div class="app-shell">
	<Sidebar open={sidebarOpen} onclose={closeSidebar} />

	<div class="app-main">
		{#if showHeader}
			<AppHeader ontogglesidebar={toggleSidebar} />
		{/if}

		<main class="app-content">
			{@render children()}
		</main>
	</div>
</div>

<style>
	.app-shell {
		display: flex;
		height: 100vh;
		overflow: hidden;
		background-color: var(--color-bg);
	}

	.app-main {
		display: flex;
		flex-direction: column;
		flex: 1;
		min-width: 0;
		overflow: hidden;
	}

	.app-content {
		flex: 1;
		overflow-y: auto;
	}
</style>
