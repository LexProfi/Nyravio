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
	import { page } from '$app/state';
	import { draftScope } from '#lib/admin/drafts.ts';
	import Button from '#lib/components/Button.svelte';
	import { beforeNavigate, goto } from '$app/navigation';
	import { authService } from '#lib/auth/service.svelte.ts';
	import SettingsTabs from '#lib/components/SettingsTabs.svelte';
	import SettingsProfileTab from '#lib/components/SettingsProfileTab.svelte';
	import SettingsChatTab from '#lib/components/SettingsChatTab.svelte';
	import SettingsDisplayTab from '#lib/components/SettingsDisplayTab.svelte';
	import SettingsAccessibilityTab from '#lib/components/SettingsAccessibilityTab.svelte';
	import SettingsAccountTab from '#lib/components/SettingsAccountTab.svelte';
	import SettingsShortcutsTab from '#lib/components/SettingsShortcutsTab.svelte';
	import SettingsToolsTab from '#lib/components/SettingsToolsTab.svelte';
	import SettingsNotificationsTab from '#lib/components/SettingsNotificationsTab.svelte';
	import SettingsApiKeysTab from '#lib/components/SettingsApiKeysTab.svelte';
	import SettingsAdminTab from '#lib/components/SettingsAdminTab.svelte';
	import SettingsSearch from '#lib/components/SettingsSearch.svelte';
	import { preferencesStore } from '#lib/stores/preferences.svelte.ts';
	import { displaySettingsStore } from '#lib/stores/displaySettings.svelte.ts';
	import {
		buildExportData,
		downloadSettingsFile,
		validateImportFile
	} from '#lib/utils/settingsPortability.ts';
	import { toast } from 'svelte-sonner';

	const setup = page.url.searchParams.get('setup');
	const target = setup === 'providers' || setup === 'models' ? setup : undefined;

	let importInputRef: HTMLInputElement | undefined = $state(undefined);

	const isAdmin = $derived(
		authService.user?.role === 'ADMIN' || authService.user?.role === 'SYSTEM_ADMIN'
	);

	let activeTab = $state(
		target && (authService.user?.role === 'ADMIN' || authService.user?.role === 'SYSTEM_ADMIN')
			? 'admin'
			: 'profile'
	);
	const tabs = $derived.by(() => {
		const base = [
			{ id: 'profile', label: 'Profile' },
			{ id: 'chat', label: 'Chat' },
			{ id: 'display', label: 'Display' },
			{ id: 'accessibility', label: 'Accessibility' },
			{ id: 'account', label: 'Account' },
			{ id: 'shortcuts', label: 'Shortcuts' },
			{ id: 'notifications', label: 'Notifications' },
			{ id: 'tools', label: 'Tools' },
			{ id: 'api-keys', label: 'API Keys' }
		];
		if (isAdmin) {
			base.push({ id: 'admin', label: 'Admin' });
		}
		return base;
	});

	const tabIds = $derived(tabs.map((t) => t.id));

	let dialog: HTMLDialogElement;
	let decide: (value: 'save' | 'discard' | 'cancel') => void;
	const drafts = draftScope(
		() =>
			new Promise((resolve) => {
				decide = resolve;
				dialog.showModal();
			})
	);
	function answer(value: 'save' | 'discard' | 'cancel') {
		dialog.close();
		decide(value);
	}
	let approved = false;
	beforeNavigate((nav) => {
		if (approved || !drafts.dirty() || nav.willUnload) return;
		nav.cancel();
		const url = nav.to?.url;
		if (url)
			void drafts.leave().then(async (ok) => {
				if (ok) {
					approved = true;
					try {
						await goto(url);
					} finally {
						approved = false;
					}
				}
			});
	});
	let settingsPage: HTMLDivElement;
	async function handleSearchNavigate(tab: string) {
		if (activeTab === tab || !(await drafts.leave())) return;
		activeTab = tab;
		settingsPage.scrollTop = 0;
	}

	function handleBack() {
		goto('/');
	}

	function handleExportSettings() {
		const data = buildExportData(preferencesStore.preferences, {
			timestampFormat: displaySettingsStore.timestampFormat,
			sidebarDefault: displaySettingsStore.sidebarDefault
		});
		downloadSettingsFile(data);
		toast.success('Settings exported');
	}

	function triggerImport() {
		importInputRef?.click();
	}

	async function handleImportFile(e: Event) {
		const input = e.target as HTMLInputElement;
		const file = input.files?.[0];
		if (!file) return;
		input.value = '';

		const text = await file.text();
		const result = validateImportFile(text);
		if (!result.valid || !result.data) {
			toast.error(result.error ?? 'Invalid settings file');
			return;
		}

		const data = result.data;
		try {
			const prefsToApply: Record<string, unknown> = {};
			for (const [key, value] of Object.entries(data.preferences)) {
				if (value !== undefined) {
					prefsToApply[key] = value;
				}
			}
			if (Object.keys(prefsToApply).length > 0) {
				await preferencesStore.update(
					prefsToApply as Parameters<typeof preferencesStore.update>[0]
				);
			}

			if (data.display) {
				if (data.display.timestampFormat) {
					displaySettingsStore.setTimestampFormat(
						data.display.timestampFormat as 'relative' | 'absolute'
					);
				}
				if (data.display.sidebarDefault) {
					displaySettingsStore.setSidebarDefault(
						data.display.sidebarDefault as 'expanded' | 'collapsed'
					);
				}
			}

			toast.success('Settings imported');
		} catch {
			toast.error('Failed to import settings');
		}
	}
</script>

<svelte:window
	onbeforeunload={(e) => {
		if (drafts.dirty()) {
			e.preventDefault();
			e.returnValue = true;
		}
	}}
/>
<dialog
	bind:this={dialog}
	aria-label="Unsaved changes"
	oncancel={(e) => {
		e.preventDefault();
		answer('cancel');
	}}
>
	<h2>Unsaved changes</h2>
	<p>Save your changes before leaving?</p>
	<div class="decisions">
		<Button onclick={() => answer('cancel')}>Cancel</Button><Button
			variant="secondary"
			onclick={() => answer('discard')}>Discard changes</Button
		><Button variant="primary" onclick={() => answer('save')}>Save changes</Button>
	</div>
</dialog>

<div class="settings-page" bind:this={settingsPage}>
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
			</button>
			<h1 class="settings-title">Settings</h1>
			<div class="search">
				<SettingsSearch onNavigate={handleSearchNavigate} availableTabs={tabIds} />
			</div>
			<div class="settings-header-actions">
				<input
					bind:this={importInputRef}
					type="file"
					accept=".json"
					class="sr-only"
					onchange={handleImportFile}
					aria-label="Import settings"
				/>
				<button type="button" class="header-action-btn" onclick={triggerImport}> Import </button>
				<button type="button" class="header-action-btn" onclick={handleExportSettings}>
					Export
				</button>
			</div>
		</header>

		<SettingsTabs {tabs} {activeTab} onchange={handleSearchNavigate} />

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
			{:else if activeTab === 'notifications'}
				<SettingsNotificationsTab />
			{:else if activeTab === 'tools'}
				<SettingsToolsTab />
			{:else if activeTab === 'api-keys'}
				<SettingsApiKeysTab />
			{:else if activeTab === 'admin' && isAdmin}
				<SettingsAdminTab {target} />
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
	dialog {
		margin: auto;
		max-width: min(94vw, 32rem);
		padding: var(--space-5);
		color: inherit;
		background: var(--color-surface);
		border: 1px solid var(--color-border);
		border-radius: var(--radius-lg);
	}
	.decisions {
		display: flex;
		gap: var(--space-2);
		flex-wrap: wrap;
		margin-top: var(--space-4);
	}

	.settings-page {
		height: 100%;
		min-width: 0;
		overflow-x: hidden;
		overflow-y: auto;
		scrollbar-gutter: stable;
		overscroll-behavior-y: contain;
		padding: 0 var(--space-4) var(--space-6);
		scroll-padding-block: 4rem var(--space-4);
	}

	.settings-container {
		width: 100%;
		min-width: 0;
		max-width: 64rem;
		margin-inline: auto;
		padding-top: var(--space-5);
		container-type: inline-size;
	}
	.settings-header {
		display: grid;
		grid-template-columns: auto 1fr minmax(14rem, 22rem) auto;
		align-items: center;
		gap: var(--space-3);
		margin-bottom: var(--space-3);
	}
	.search {
		min-width: 0;
	}
	@container (max-width:40rem) {
		.settings-header {
			grid-template-columns: auto 1fr auto;
			gap: var(--space-2);
		}
		.search {
			grid-column: 1/-1;
			grid-row: 2;
		}
		.settings-header .settings-title {
			font-size: var(--font-size-lg);
		}
		.settings-header .header-action-btn {
			padding-inline: var(--space-2);
		}
	}
	@container (max-width:19rem) {
		.settings-header {
			column-gap: var(--space-1);
		}
		.settings-header .header-action-btn {
			padding-inline: var(--space-1);
			border-color: transparent;
		}
	}
	.settings-header-actions {
		display: flex;
		gap: var(--space-2);
		margin-left: auto;
	}

	.header-action-btn {
		min-height: 2.125rem;
		padding: var(--space-1) var(--space-3);
		font-size: var(--font-size-xs);
		font-family: var(--font-sans);
		color: var(--color-text-secondary);
		background: none;
		border: 1px solid var(--color-border-default);
		border-radius: var(--radius-md);
		cursor: pointer;
		transition: background-color var(--duration-fast) var(--ease-out);
	}

	.header-action-btn:hover {
		background: var(--color-state-hover-bg);
		color: var(--color-text-primary);
	}

	.sr-only {
		position: absolute;
		width: 1px;
		height: 1px;
		padding: 0;
		margin: -1px;
		overflow: hidden;
		clip: rect(0, 0, 0, 0);
		white-space: nowrap;
		border-width: 0;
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
		width: 2rem;
		height: 2rem;
		justify-content: center;
		border-radius: var(--radius-md);
		transition: color var(--duration-fast) var(--ease-out);
	}

	.back-link:hover {
		background: var(--color-state-hover-bg);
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
		overflow-wrap: anywhere;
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
	@media (pointer: coarse) {
		.header-action-btn,
		.back-link {
			min-height: var(--space-11);
		}
	}
	.settings-panel :global(:is(.form-overlay, .dependency) .form-card),
	.settings-panel :global(.kb-dialog) {
		overscroll-behavior: contain;
		scroll-padding-block: 4rem 5rem;
		padding: var(--space-4);
	}
	.settings-panel :global(:is(.form-overlay, .dependency, .kb-dialog) .form-title),
	.settings-panel :global(:is(.form-overlay, .dependency, .kb-dialog) .form-actions) {
		position: sticky;
		z-index: 2;
		background: var(--color-surface);
		margin-inline: calc(-1 * var(--space-4));
		padding: var(--space-3) var(--space-4);
	}
	.settings-panel :global(:is(.form-overlay, .dependency, .kb-dialog) .form-title) {
		top: calc(-1 * var(--space-4));
		margin-top: calc(-1 * var(--space-4));
		border-bottom: 1px solid var(--color-border-subtle);
	}
	.settings-panel :global(:is(.form-overlay, .dependency, .kb-dialog) .form-actions) {
		bottom: calc(-1 * var(--space-4));
		margin-bottom: calc(-1 * var(--space-4));
		border-top: 1px solid var(--color-border-subtle);
	}
	@media (max-height: 30rem) {
		.settings-panel :global(:is(.form-overlay, .dependency, .kb-dialog) .form-title),
		.settings-panel :global(:is(.form-overlay, .dependency, .kb-dialog) .form-actions) {
			position: static;
		}
	}

	.settings-panel :global(input),
	.settings-panel :global(select),
	.settings-panel :global(textarea) {
		min-width: 0;
		max-width: 100%;
	}
</style>
