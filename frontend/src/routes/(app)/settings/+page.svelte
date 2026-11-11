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
	import { goto } from '$app/navigation';
	import { authService } from '#lib/auth/service.svelte.ts';
	import SettingsTabs from '#lib/components/SettingsTabs.svelte';
	import SettingsProfileTab from '#lib/components/SettingsProfileTab.svelte';
	import SettingsChatTab from '#lib/components/SettingsChatTab.svelte';
	import SettingsDisplayTab from '#lib/components/SettingsDisplayTab.svelte';
	import SettingsAccessibilityTab from '#lib/components/SettingsAccessibilityTab.svelte';
	import SettingsAccountTab from '#lib/components/SettingsAccountTab.svelte';
	import SettingsShortcutsTab from '#lib/components/SettingsShortcutsTab.svelte';
	import SettingsToolsTab from '#lib/components/SettingsToolsTab.svelte';
	import SettingsAdminTab from '#lib/components/SettingsAdminTab.svelte';

	let activeTab = $state('profile');

	const isAdmin = $derived(
		authService.user?.role === 'ADMIN' || authService.user?.role === 'SYSTEM_ADMIN'
	);

	const tabs = $derived.by(() => {
		const base = [
			{ id: 'profile', label: 'Profile' },
			{ id: 'chat', label: 'Chat' },
			{ id: 'display', label: 'Display' },
			{ id: 'accessibility', label: 'Accessibility' },
			{ id: 'account', label: 'Account' },
			{ id: 'shortcuts', label: 'Shortcuts' },
			{ id: 'tools', label: 'Tools' }
		];
		if (isAdmin) {
			base.push({ id: 'admin', label: 'Admin' });
		}
		return base;
	});

	function handleBack() {
		goto('/');
	}
</script>

<div class="settings-page">
	<div class="settings-container">
		<header class="settings-header">
			<button type="button" class="back-link" onclick={handleBack} aria-label="Back to chat">
				<svg
					width="16"
					height="16"
					viewBox="0 0 24 24"
					fill="none"
					stroke="currentColor"
					stroke-width="2"
					stroke-linecap="round"
					stroke-linejoin="round"
					aria-hidden="true"
				>
					<path d="m15 18-6-6 6-6" />
				</svg>
				<span>Chat</span>
			</button>
			<h1 class="settings-title">Settings</h1>
		</header>

		<SettingsTabs {tabs} {activeTab} onchange={(id) => (activeTab = id)} />

		<div
			id="tabpanel-{activeTab}"
			role="tabpanel"
			aria-labelledby="tab-{activeTab}"
			class="settings-panel"
		>
			{#if activeTab === 'profile'}
				<SettingsProfileTab />
			{:else if activeTab === 'chat'}
				<SettingsChatTab />
			{:else if activeTab === 'display'}
				<SettingsDisplayTab />
			{:else if activeTab === 'accessibility'}
				<SettingsAccessibilityTab />
			{:else if activeTab === 'account'}
				<SettingsAccountTab />
			{:else if activeTab === 'shortcuts'}
				<SettingsShortcutsTab />
			{:else if activeTab === 'tools'}
				<SettingsToolsTab />
			{:else if activeTab === 'admin' && isAdmin}
				<SettingsAdminTab />
			{:else}
				<div class="coming-soon">
					<svg
						width="32"
						height="32"
						viewBox="0 0 24 24"
						fill="none"
						stroke="currentColor"
						stroke-width="1.5"
						stroke-linecap="round"
						stroke-linejoin="round"
						aria-hidden="true"
						class="coming-soon-icon"
					>
						<circle cx="12" cy="12" r="10" />
						<polyline points="12 6 12 12 16 14" />
					</svg>
					<p class="coming-soon-text">Coming soon</p>
					<p class="coming-soon-desc">This section is not yet available.</p>
				</div>
			{/if}
		</div>
	</div>
</div>

<style>
	.settings-page {
		height: 100%;
		min-width: 0;
		overflow-x: hidden;
		overflow-y: auto;
		scrollbar-gutter: stable;
		overscroll-behavior-y: contain;
		padding: var(--space-6) var(--space-4);
	}

	.settings-container {
		width: 100%;
		min-width: 0;
		max-width: 45rem;
		margin: 0 auto;
	}

	.settings-header {
		display: flex;
		flex-direction: column;
		gap: var(--space-3);
		margin-bottom: var(--space-6);
	}

	.back-link {
		display: inline-flex;
		align-items: center;
		gap: var(--space-1);
		border: none;
		background: none;
		font-family: var(--font-sans);
		font-size: var(--font-size-sm);
		color: var(--color-text-tertiary);
		cursor: pointer;
		padding: var(--space-2) var(--space-3);
		align-self: flex-start;
		transition: color var(--duration-fast) var(--ease-out);
	}

	.back-link:hover {
		color: var(--color-text-primary);
	}

	.back-link:focus-visible {
		outline: 2px solid var(--color-border-focus);
		outline-offset: 2px;
	}

	.settings-title {
		font-size: var(--font-size-xl);
		font-weight: var(--font-weight-semibold);
		color: var(--color-text-primary);
		margin: 0;
	}

	.settings-panel {
		min-width: 0;
		min-height: 200px;
	}

	.coming-soon {
		display: flex;
		flex-direction: column;
		align-items: center;
		justify-content: center;
		padding: var(--space-12) 0;
		gap: var(--space-2);
	}

	.coming-soon-icon {
		color: var(--color-text-disabled);
	}

	.coming-soon-text {
		font-size: var(--font-size-base);
		font-weight: var(--font-weight-medium);
		color: var(--color-text-secondary);
		margin: 0;
	}

	.coming-soon-desc {
		font-size: var(--font-size-sm);
		color: var(--color-text-tertiary);
		margin: 0;
	}

	@media (prefers-reduced-motion: reduce) {
		.back-link {
			transition: none;
		}
	}
</style>
