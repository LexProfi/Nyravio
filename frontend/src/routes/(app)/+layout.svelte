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
	import { onMount } from 'svelte';
	import { goto } from '$app/navigation';
	import Sidebar from '#lib/layouts/Sidebar.svelte';
	import AppHeader from '#lib/layouts/AppHeader.svelte';
	import { breakpointStore } from '#lib/stores/breakpoint.svelte.ts';
	import { chatStore } from '#lib/chat/store.svelte.ts';
	import { modelStore } from '#lib/model/store.svelte.ts';
	import { eventStore } from '#lib/events/store.svelte.ts';
	import type { LayoutProps } from './$types';

	let { children }: LayoutProps = $props();
	let sidebarOpen = $state(false);

	const showHeader = $derived(!breakpointStore.hasPersistentSidebar);

	onMount(() => {
		chatStore.loadThreads();
		modelStore.loadModels();
		eventStore.connect();
	});

	function toggleSidebar() {
		sidebarOpen = !sidebarOpen;
	}

	function closeSidebar() {
		sidebarOpen = false;
	}

	function handleNewChat() {
		goto('/');
		closeSidebar();
	}

	function handleThreadSelect(threadId: string) {
		goto(`/chat/${threadId}`);
	}
</script>

<div class="app-shell">
	<Sidebar
		open={sidebarOpen}
		onclose={closeSidebar}
		onnewchat={handleNewChat}
		onthreadselect={handleThreadSelect}
	/>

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
		overflow: hidden;
	}
</style>
