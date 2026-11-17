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
		<section class="settings-section">
			<h2 class="section-label">Notification categories</h2>
			<p class="section-description">Choose which types of notifications you want to receive.</p>

			<label class="toggle-row">
				<input
					type="checkbox"
					class="toggle-input"
					checked={prefs.notifySharedConversation ?? true}
					onchange={handleSharedConversationChange}
				/>
				<span class="toggle-switch"></span>
				<span class="toggle-content">
					<span class="toggle-label">Shared conversations</span>
					<span class="toggle-desc"
						>Notify when someone shares a conversation with you or adds you as a collaborator</span
					>
				</span>
			</label>

			<label class="toggle-row">
				<input
					type="checkbox"
					class="toggle-input"
					checked={prefs.notifySystemAnnouncements ?? true}
					onchange={handleSystemAnnouncementsChange}
				/>
				<span class="toggle-switch"></span>
				<span class="toggle-content">
					<span class="toggle-label">System announcements</span>
					<span class="toggle-desc"
						>Important updates about service changes, maintenance, and new features</span
					>
				</span>
			</label>

			<label class="toggle-row">
				<input
					type="checkbox"
					class="toggle-input"
					checked={prefs.notifyQuotaWarnings ?? true}
					onchange={handleQuotaWarningsChange}
				/>
				<span class="toggle-switch"></span>
				<span class="toggle-content">
					<span class="toggle-label">Quota warnings</span>
					<span class="toggle-desc"
						>Alerts when you are approaching or have exceeded your usage quota</span
					>
				</span>
			</label>
		</section>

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
		gap: var(--space-6);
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

	.settings-section {
		border: none;
		padding: 0;
		margin: 0;
		display: flex;
		flex-direction: column;
		min-width: 0;
		gap: var(--space-2);
	}

	.section-label {
		font-size: var(--font-size-sm);
		font-weight: var(--font-weight-semibold);
		color: var(--color-text-primary);
		padding: 0;
	}

	.section-description {
		font-size: var(--font-size-xs);
		color: var(--color-text-tertiary);
		margin: 0;
		line-height: var(--line-height-relaxed);
	}

	.toggle-row {
		display: flex;
		align-items: flex-start;
		gap: var(--space-3);
		padding: var(--space-2_5) var(--space-3);
		border: 1px solid var(--color-border-subtle);
		border-radius: var(--radius-md);
		cursor: pointer;
		transition:
			border-color var(--duration-fast) var(--ease-out),
			background-color var(--duration-fast) var(--ease-out);
	}

	.toggle-row:hover {
		border-color: var(--color-border-default);
		background: var(--color-state-hover-bg);
	}

	.toggle-input {
		position: absolute;
		width: 1px;
		height: 1px;
		padding: 0;
		margin: -1px;
		overflow: hidden;
		clip: rect(0, 0, 0, 0);
		white-space: nowrap;
		border: 0;
	}

	.toggle-switch {
		flex-shrink: 0;
		position: relative;
		width: 36px;
		height: 20px;
		border-radius: var(--radius-full);
		background: var(--color-border-default);
		margin-top: var(--space-0_5);
		transition: background-color var(--duration-fast) var(--ease-out);
	}

	.toggle-switch::after {
		content: '';
		position: absolute;
		top: 2px;
		left: 2px;
		width: 16px;
		height: 16px;
		border-radius: var(--radius-full);
		background: white;
		transition: transform var(--duration-fast) var(--ease-out);
	}

	.toggle-input:checked + .toggle-switch {
		background: var(--color-accent-base);
	}

	.toggle-input:checked + .toggle-switch::after {
		transform: translateX(16px);
	}

	.toggle-row:has(.toggle-input:focus-visible) {
		outline: 2px solid var(--color-border-focus);
		outline-offset: 2px;
	}

	.toggle-content {
		display: flex;
		flex-direction: column;
		gap: var(--space-0_5);
	}

	.toggle-label {
		font-size: var(--font-size-sm);
		font-weight: var(--font-weight-medium);
		color: var(--color-text-primary);
	}

	.toggle-desc {
		font-size: var(--font-size-xs);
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

	@media (prefers-reduced-motion: reduce) {
		.toggle-row,
		.toggle-switch,
		.toggle-switch::after {
			transition: none;
		}
	}
</style>
