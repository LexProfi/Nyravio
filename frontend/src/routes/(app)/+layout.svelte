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
	import { toast } from 'svelte-sonner';
	import Sidebar from '#lib/layouts/Sidebar.svelte';
	import AppHeader from '#lib/layouts/AppHeader.svelte';
	import { breakpointStore } from '#lib/stores/breakpoint.svelte.ts';
	import { displaySettingsStore } from '#lib/stores/displaySettings.svelte.ts';
	import { chatStore } from '#lib/chat/store.svelte.ts';
	import { modelStore } from '#lib/model/store.svelte.ts';
	import { eventStore } from '#lib/events/store.svelte.ts';
	import { notificationStore } from '#lib/notifications/store.svelte.ts';
	import { mapEventToNotification, shouldShowToast } from '#lib/notifications/bridge.ts';
	import ErrorBanner from '#lib/errors/ErrorBanner.svelte';
	import SessionExpiredModal from '#lib/errors/SessionExpiredModal.svelte';
	import { heartbeatService } from '#lib/errors/heartbeat.svelte.ts';
	import type { LayoutProps } from './$types';

	let { children }: LayoutProps = $props();
	let sidebarOpen = $state(false);

	const showHeader = $derived(!breakpointStore.hasPersistentSidebar);

	const TOAST_DISPATCH: Record<string, typeof toast.info> = {
		info: toast.info,
		success: toast.success,
		warning: toast.warning,
		error: toast.error
	};

	onMount(() => {
		if (
			displaySettingsStore.sidebarDefault === 'expanded' &&
			breakpointStore.hasPersistentSidebar
		) {
			sidebarOpen = true;
		}

		chatStore.loadThreads();
		modelStore.loadModels();
		eventStore.connect();
		heartbeatService.start();

		const unsubscribe = eventStore.subscribe('*', (event) => {
			if (event.type.startsWith('system.')) return;
			const notification = mapEventToNotification(event);
			if (!notification) return;
			notificationStore.add(notification);
			if (shouldShowToast(event.type)) {
				const toastFn = TOAST_DISPATCH[notification.severity] ?? toast.info;
				toastFn(notification.title, { description: notification.description });
			}
		});

		return () => {
			unsubscribe();
			heartbeatService.stop();
		};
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

		<ErrorBanner />

		<main class="app-content">
			{@render children()}
		</main>
	</div>
</div>

<SessionExpiredModal />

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
