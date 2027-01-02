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
	import SettingsSwitch from './SettingsSwitch.svelte';
	import SettingsRow from './SettingsRow.svelte';
	import { preferencesStore } from '#lib/stores/preferences.svelte.ts';
	import { onMount } from 'svelte';

	const prefs = $derived(preferencesStore.preferences);

	onMount(() => {
		if (!preferencesStore.loaded) {
			void preferencesStore.load();
		}
	});

	function handleSharedConversationChange(e: Event) {
		const checked = (e.target as HTMLInputElement).checked;
		void preferencesStore.update({ notifySharedConversation: checked });
	}

	function handleSystemAnnouncementsChange(e: Event) {
		const checked = (e.target as HTMLInputElement).checked;
		void preferencesStore.update({ notifySystemAnnouncements: checked });
	}

	function handleQuotaWarningsChange(e: Event) {
		const checked = (e.target as HTMLInputElement).checked;
		void preferencesStore.update({ notifyQuotaWarnings: checked });
	}
</script>

<div class="notifications-settings">
	{#if preferencesStore.isLoading && !preferencesStore.loaded}
		<div class="loading-state">
			<span class="loading-text">Loading notification preferences…</span>
		</div>
	{/if}

	<div
		class="notifications-content"
		class:visually-hidden={preferencesStore.isLoading && !preferencesStore.loaded}
	>
		<SettingsRow
			title="Notification categories"
			description="Choose which types of notifications you want to receive."
		>
			<SettingsSwitch
				label="Shared conversations"
				description="Notify when someone shares a conversation with you or adds you as a collaborator"
				checked={prefs.notifySharedConversation ?? true}
				onchange={handleSharedConversationChange}
			/>

			<SettingsSwitch
				label="System announcements"
				description="Important updates about service changes, maintenance, and new features"
				checked={prefs.notifySystemAnnouncements ?? true}
				onchange={handleSystemAnnouncementsChange}
			/>

			<SettingsSwitch
				label="Quota warnings"
				description="Alerts when you are approaching or have exceeded your usage quota"
				checked={prefs.notifyQuotaWarnings ?? true}
				onchange={handleQuotaWarningsChange}
			/>
		</SettingsRow>

		{#if preferencesStore.saveError}
			<div class="save-error" role="alert">
				{preferencesStore.saveError}
			</div>
		{/if}

		{#if preferencesStore.isSaving}
			<p class="save-status" role="status">Saving…</p>
		{/if}
	</div>
</div>

<style>
	.notifications-settings {
		min-width: 0;
		display: flex;
		flex-direction: column;
		gap: 0;
	}

	.notifications-content {
		display: contents;
	}

	.visually-hidden {
		display: none;
	}

	.loading-state {
		display: flex;
		justify-content: center;
		padding: var(--space-8) 0;
	}

	.loading-text {
		font-size: var(--font-size-sm);
		color: var(--color-text-tertiary);
	}

	.save-error {
		font-size: var(--font-size-xs);
		color: var(--color-interactive-destructive);
		padding: var(--space-2) var(--space-3);
		background: var(--color-surface-sunken);
		border-radius: var(--radius-md);
	}

	.save-status {
		font-size: var(--font-size-xs);
		color: var(--color-text-tertiary);
		margin: 0;
	}
</style>
