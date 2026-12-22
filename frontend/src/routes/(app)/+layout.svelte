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
	import { preferencesStore } from '#lib/stores/preferences.svelte.ts';
	import { eventStore } from '#lib/events/store.svelte.ts';
	import { notificationStore } from '#lib/notifications/store.svelte.ts';
	import { mapEventToNotification, shouldShowToast } from '#lib/notifications/bridge.ts';
	import { shortcutStore } from '#lib/shortcuts/registry.svelte.ts';
	import { findMatchingShortcut } from '#lib/shortcuts/listener.ts';
	import ShortcutsPanel from '#lib/components/ShortcutsPanel.svelte';
	import CommandPalette from '#lib/components/CommandPalette.svelte';
	import SearchModal from '#lib/components/SearchModal.svelte';
	import { commandStore } from '#lib/palette/commands.svelte.ts';
	import { paletteHistoryStore } from '#lib/palette/history.svelte.ts';
	import { themeStore } from '#lib/theme/store.svelte.ts';
	import { projectStore } from '#lib/projects/store.svelte.ts';
	import { onboardingStore } from '#lib/onboarding/store.svelte.ts';
	import OnboardingWizard from '#lib/onboarding/OnboardingWizard.svelte';
	import CreateProjectDialog from '#lib/components/CreateProjectDialog.svelte';
	import ErrorBanner from '#lib/errors/ErrorBanner.svelte';
	import SessionExpiredModal from '#lib/errors/SessionExpiredModal.svelte';
	import { heartbeatService } from '#lib/errors/heartbeat.svelte.ts';
	import { sttStore } from '#lib/stt/store.svelte.ts';
	import { folderStore } from '#lib/folders/store.svelte.ts';
	import BottomTabBar from '#lib/components/BottomTabBar.svelte';
	import { createSwipeListener } from '#lib/gestures/swipe.ts';
	import type { LayoutProps } from './$types';

	let { children }: LayoutProps = $props();
	let sidebarOpen = $state(false);
	let sidebarCollapsed = $state(false);
	let showShortcutsPanel = $state(false);
	let showPalette = $state(false);
	let showCreateProject = $state(false);
	let showSearch = $state(false);

	const showHeader = $derived(!breakpointStore.hasPersistentSidebar || sidebarCollapsed);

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

		paletteHistoryStore.initialize();

		shortcutStore.registerAction('new-conversation', () => handleNewChat());
		shortcutStore.registerAction('toggle-sidebar', () => toggleSidebar());
		shortcutStore.registerAction('go-to-settings', () => goto('/settings'));
		shortcutStore.registerAction('show-shortcuts', () => {
			showShortcutsPanel = !showShortcutsPanel;
		});
		shortcutStore.registerAction('open-palette', () => {
			showPalette = !showPalette;
		});
		shortcutStore.registerAction('open-search', () => {
			showSearch = !showSearch;
		});
		shortcutStore.registerAction('toggle-dictation', () => {
			if (sttStore.state === 'listening') {
				// Stop uses the callback already registered by MicButton
				void sttStore.stopAndTranscribe();
			} else if (sttStore.state === 'idle') {
				// Find composer's MicButton click to start via its callback
				const micBtn = document.querySelector<HTMLButtonElement>('.mic-btn');
				if (micBtn && !micBtn.disabled) {
					micBtn.click();
				}
			}
		});

		commandStore.registerMany([
			{
				id: 'cmd-new-conversation',
				label: 'New conversation',
				category: 'general',
				keywords: ['chat', 'create'],
				execute: () => handleNewChat()
			},
			{
				id: 'cmd-toggle-sidebar',
				label: 'Toggle sidebar',
				category: 'general',
				keywords: ['panel', 'nav'],
				execute: () => toggleSidebar()
			},
			{
				id: 'cmd-open-settings',
				label: 'Open settings',
				category: 'navigation',
				keywords: ['preferences', 'config'],
				execute: () => goto('/settings')
			},
			{
				id: 'cmd-show-shortcuts',
				label: 'Show keyboard shortcuts',
				category: 'general',
				keywords: ['keys', 'hotkeys', 'bindings'],
				execute: () => {
					showShortcutsPanel = true;
				}
			},
			{
				id: 'cmd-toggle-theme',
				label: 'Toggle theme',
				category: 'appearance',
				keywords: ['dark', 'light', 'mode'],
				execute: () => {
					themeStore.setTheme(themeStore.resolved === 'light' ? 'dark' : 'light');
				}
			},
			{
				id: 'cmd-new-project',
				label: 'New project',
				category: 'general',
				keywords: ['create', 'workspace'],
				execute: () => {
					showCreateProject = true;
				}
			},
			{
				id: 'cmd-search-conversations',
				label: 'Search conversations',
				category: 'general',
				keywords: ['find', 'search', 'query'],
				execute: () => {
					showSearch = true;
				}
			},
			{
				id: 'cmd-personal-workspace',
				label: 'Switch to personal workspace',
				category: 'navigation',
				keywords: ['home', 'global'],
				execute: () => {
					projectStore.setContext({ type: 'personal' });
					goto('/');
				}
			}
		]);

		chatStore.loadThreads().then(() => {
			onboardingStore.detectFirstRun();
		});
		modelStore.loadModels();
		preferencesStore.load().then(() => {
			if (preferencesStore.loaded) {
				modelStore.syncFromPreferences(preferencesStore.preferences);
			}
		});
		projectStore.loadProjects();
		folderStore.loadFolders();
		eventStore.connect();
		heartbeatService.start();

		const destroySwipe = breakpointStore.isCompact
			? createSwipeListener(window, {
					onSwipeRight: () => {
						if (!sidebarOpen) sidebarOpen = true;
					},
					onSwipeLeft: () => {
						if (sidebarOpen) sidebarOpen = false;
					}
				})
			: undefined;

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
			shortcutStore.unregisterAction('new-conversation');
			shortcutStore.unregisterAction('toggle-sidebar');
			shortcutStore.unregisterAction('go-to-settings');
			shortcutStore.unregisterAction('show-shortcuts');
			shortcutStore.unregisterAction('open-palette');
			shortcutStore.unregisterAction('open-search');
			shortcutStore.unregisterAction('toggle-dictation');
			commandStore.unregisterMany([
				'cmd-new-conversation',
				'cmd-toggle-sidebar',
				'cmd-open-settings',
				'cmd-show-shortcuts',
				'cmd-toggle-theme',
				'cmd-search-conversations',
				'cmd-new-project',
				'cmd-personal-workspace'
			]);
			unsubscribe();
			destroySwipe?.();
			heartbeatService.stop();
		};
	});

	function toggleSidebar() {
		if (breakpointStore.hasPersistentSidebar && sidebarCollapsed) {
			sidebarCollapsed = false;
		} else {
			sidebarOpen = !sidebarOpen;
		}
	}

	function collapseSidebar() {
		sidebarCollapsed = true;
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

	function handleShortcutKeydown(event: KeyboardEvent) {
		if (showShortcutsPanel || showPalette || showSearch) return;

		const el = document.activeElement;
		const isTextInput =
			el instanceof HTMLTextAreaElement ||
			(el instanceof HTMLInputElement && (!el.type || el.type === 'text' || el.type === 'search'));
		if (isTextInput && (event.ctrlKey || event.metaKey) && !event.shiftKey && !event.altKey) {
			const k = event.key.toLowerCase();
			if (k === 'b' || k === 'n') return;
		}

		const activeShortcuts = shortcutStore.getActiveShortcuts();
		const match = findMatchingShortcut(event, activeShortcuts, (id) =>
			shortcutStore.getBinding(id)
		);
		if (match) {
			event.preventDefault();
			shortcutStore.executeAction(match.id);
		}
	}

	function closeShortcutsPanel() {
		showShortcutsPanel = false;
	}

	function closePalette() {
		showPalette = false;
	}
</script>

<svelte:window onkeydown={handleShortcutKeydown} />

<div class="app-shell">
	<Sidebar
		open={sidebarOpen}
		collapsed={sidebarCollapsed}
		onclose={closeSidebar}
		oncollapse={collapseSidebar}
		onnewchat={handleNewChat}
		onsearch={() => (showSearch = true)}
		onthreadselect={handleThreadSelect}
		onnewproject={() => (showCreateProject = true)}
		onprojectselect={(id) => goto(`/projects/${id}`)}
	/>

	<div class="app-main">
		{#if showHeader}
			<AppHeader ontogglesidebar={toggleSidebar} sidebaropen={sidebarOpen} />
		{/if}

		<ErrorBanner />

		<main class="app-content">
			{@render children()}
		</main>
	</div>
</div>

{#if breakpointStore.isCompact}
	<BottomTabBar
		onchat={handleNewChat}
		onsearch={() => (showSearch = true)}
		onprojects={() => goto('/projects')}
		onsettings={() => goto('/settings')}
	/>
{/if}

<SessionExpiredModal />
<ShortcutsPanel open={showShortcutsPanel} onclose={closeShortcutsPanel} />
<CommandPalette open={showPalette} onclose={closePalette} />
<SearchModal open={showSearch} onclose={() => (showSearch = false)} />

<CreateProjectDialog
	open={showCreateProject}
	onclose={() => (showCreateProject = false)}
	oncreated={(id) => goto(`/projects/${id}`)}
/>

{#if onboardingStore.isActive}
	<OnboardingWizard
		onsendmessage={async (content) => {
			const threadId = await chatStore.startConversation(content);
			if (!threadId) return;
			goto(`/chat/${threadId}`);
		}}
	/>
{/if}

<style>
	.app-shell {
		display: flex;
		height: 100dvh;
		height: 100vh;
		overflow: hidden;
		background-color: var(--color-bg);
	}

	@supports (height: 100dvh) {
		.app-shell {
			height: 100dvh;
		}
	}

	.app-main {
		display: flex;
		flex-direction: column;
		flex: 1;
		min-width: 0;
		min-height: 0;
		overflow: hidden;
		padding-right: env(safe-area-inset-right, 0px);
	}

	.app-content {
		flex: 1;
		min-height: 0;
		overflow: hidden;
	}

	@media (max-width: 767px) {
		.app-content {
			padding-bottom: calc(56px + env(safe-area-inset-bottom, 0px));
		}
	}
</style>
