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
	import { onDestroy, onMount, untrack } from 'svelte';
	import { AdminCatalogs } from '#lib/admin/catalogs.ts';
	import { SvelteSet } from 'svelte/reactivity';
	import ModelManagement from './admin/ModelManagement.svelte';
	import ProviderManagement from './admin/ProviderManagement.svelte';
	import FederationProviders from './admin/FederationProviders.svelte';
	import UserManagement from './admin/UserManagement.svelte';
	import ToolServers from './admin/ToolServers.svelte';
	import ContextEngineTelemetry from './admin/ContextEngineTelemetry.svelte';
	import SharingSettings from './admin/SharingSettings.svelte';
	import BackgroundTasksConfig from './admin/BackgroundTasksConfig.svelte';
	import ResponsePreferences from './admin/ResponsePreferences.svelte';
	import SystemPromptConfig from './admin/SystemPromptConfig.svelte';
	import PersonalMemoryConfig from './admin/PersonalMemoryConfig.svelte';
	import PersonalToolServersConfig from './admin/PersonalToolServersConfig.svelte';
	import WebSearchConfig from './admin/WebSearchConfig.svelte';
	import ImageGenerationConfig from './admin/ImageGenerationConfig.svelte';
	import SpeechToTextConfig from './admin/SpeechToTextConfig.svelte';
	import KnowledgeBase from './admin/KnowledgeBase.svelte';
	import GroupManagement from './admin/GroupManagement.svelte';
	import PermissionManagement from './admin/PermissionManagement.svelte';

	let { target }: { target?: 'models' | 'providers' } = $props();
	const sections = [
		{
			id: 'models',
			title: 'Model Management',
			description: 'Registrations, capabilities and defaults'
		},
		{ id: 'providers', title: 'LLM Providers', description: 'Connections and credentials' },
		{
			id: 'federation',
			title: 'Federation Providers',
			description: 'Single sign-on with OIDC or SAML'
		},
		{ id: 'users', title: 'User Management', description: 'Accounts, roles and sign-in activity' },
		{ id: 'groups', title: 'Group Management', description: 'Membership and group details' },
		{ id: 'permissions', title: 'Permission Management', description: 'User and group access' },
		{ id: 'toolservers', title: 'Tool Servers', description: 'MCP connections and diagnostics' },
		{ id: 'sharing', title: 'Public sharing', description: 'Public links and expiration' },
		{
			id: 'background-tasks',
			title: 'Background Tasks',
			description: 'Task models and generation prompts'
		},
		{
			id: 'system-prompt',
			title: 'System Prompt',
			description: 'Organization instructions and personalization templates'
		},
		{
			id: 'personal-memory',
			title: 'Personal Memory',
			description: 'Extraction, retrieval and limits'
		},
		{
			id: 'personal-tool-servers',
			title: 'Personal Tool Servers',
			description: 'User connections, trust and audit visibility'
		},
		{ id: 'web-search', title: 'Web Search', description: 'Providers, access and result limits' },
		{
			id: 'image-generation',
			title: 'Image Generation',
			description: 'Providers, quotas and safety filters'
		},
		{
			id: 'speech-to-text',
			title: 'Speech-to-Text',
			description: 'Dictation providers and limits'
		},
		{ id: 'knowledge-base', title: 'Knowledge Base', description: 'Shared document collections' },
		{
			id: 'telemetry',
			title: 'Context Engine',
			description: 'Context assembly, token budgets and performance'
		}
	];
	const visibleSections = $derived(
		sections.filter(
			(section) => section.id !== 'telemetry' || authService.user?.role === 'SYSTEM_ADMIN'
		)
	);
	const headers: Record<string, HTMLButtonElement> = {};
	function jump(id: string) {
		const header = headers[id];
		if (!header) return;
		expandedSections.add(id);
		header.focus({ preventScroll: true });
		header.scrollIntoView({ block: 'start' });
	}
	onMount(() => {
		if (target) jump(target);
	});
	const catalogs = new AdminCatalogs();
	onDestroy(catalogs.dispose);
	const visited = new SvelteSet<string>();
	let expandedSections = new SvelteSet([
		'models',
		...(untrack(() => target) === 'providers' ? ['providers'] : [])
	]);

	function toggleSection(id: string) {
		if (expandedSections.has(id)) {
			visited.add(id);
			expandedSections.delete(id);
		} else {
			expandedSections.add(id);
		}
	}
</script>

<div class="admin-settings">
	<div class="admin-notice">
		<svg
			width="14"
			height="14"
			viewBox="0 0 24 24"
			fill="none"
			stroke="currentColor"
			stroke-width="2"
			stroke-linecap="round"
			stroke-linejoin="round"
			aria-hidden="true"
		>
			<path d="M12 22s8-4 8-10V5l-8-3-8 3v7c0 6 8 10 8 10z" />
		</svg>
		<span>These settings affect all users on this instance.</span>
	</div>

	<div class="navigation">
		<select
			aria-label="Jump to section"
			onchange={(e) => {
				jump(e.currentTarget.value);
				e.currentTarget.value = '';
			}}
		>
			<option value="">Jump to section…</option>
			{#each visibleSections as section (section.id)}
				<option value={section.id}>{section.title}</option>
			{/each}
		</select>
		<button type="button" onclick={() => goto('/projects?view=pending')}
			>Project deletion requests <span aria-hidden="true">→</span></button
		>
	</div>
	{#each visibleSections as section (section.id)}
		{@const expanded = expandedSections.has(section.id)}
		<div class="admin-section">
			<button
				type="button"
				class="section-header"
				bind:this={headers[section.id]}
				onclick={() => toggleSection(section.id)}
				aria-expanded={expanded}
			>
				<span class="section-header-text">
					<span class="section-title">{section.title}</span>
					<span class="section-desc">{section.description}</span>
				</span>
				<svg
					width="16"
					height="16"
					viewBox="0 0 24 24"
					fill="none"
					stroke="currentColor"
					stroke-width="2"
					stroke-linecap="round"
					stroke-linejoin="round"
					class="chevron"
					class:expanded
					aria-hidden="true"
				>
					<polyline points="6 9 12 15 18 9" />
				</svg>
			</button>
			{#if expanded || visited.has(section.id)}
				<div class="section-body" hidden={!expanded}>
					{#if section.id === 'models'}<ModelManagement {catalogs} />
					{:else if section.id === 'providers'}<ProviderManagement {catalogs} />
					{:else if section.id === 'federation'}<FederationProviders />
					{:else if section.id === 'users'}<UserManagement />
					{:else if section.id === 'groups'}<GroupManagement {catalogs} />
					{:else if section.id === 'permissions'}<PermissionManagement {catalogs} />
					{:else if section.id === 'toolservers'}<ToolServers {catalogs} />
					{:else if section.id === 'sharing'}<SharingSettings />
					{:else if section.id === 'background-tasks'}<BackgroundTasksConfig {catalogs} />
					{:else if section.id === 'system-prompt'}<SystemPromptConfig /><ResponsePreferences />
					{:else if section.id === 'personal-memory'}<PersonalMemoryConfig />
					{:else if section.id === 'personal-tool-servers'}<PersonalToolServersConfig />
					{:else if section.id === 'web-search'}<WebSearchConfig />
					{:else if section.id === 'image-generation'}<ImageGenerationConfig {catalogs} />
					{:else if section.id === 'speech-to-text'}<SpeechToTextConfig {catalogs} />
					{:else if section.id === 'knowledge-base'}<KnowledgeBase />
					{:else if section.id === 'telemetry'}<ContextEngineTelemetry {catalogs} />{/if}
				</div>
			{/if}
		</div>
	{/each}
</div>

<style>
	.admin-settings {
		container-type: inline-size;
		overflow-wrap: anywhere;
	}
	.admin-settings :global(.server-header),
	.admin-settings :global(.provider-header) {
		flex-wrap: wrap;
		gap: var(--space-2);
	}
	.admin-settings :global(.meta-item),
	.admin-settings :global(.server-info) {
		min-width: 0;
		white-space: normal;
		overflow-wrap: anywhere;
	}
	.admin-settings :global(table:is(.user-table, .group-table, .grants-table, .member-table)) {
		width: 100%;
		table-layout: fixed;
	}
	.admin-settings
		:global(table:is(.user-table, .group-table, .grants-table, .member-table) :is(th, td)) {
		min-width: 0;
		white-space: normal;
		overflow-wrap: anywhere;
	}
	.admin-settings :global(.group-table > thead th:first-child) {
		width: 28%;
	}
	.admin-settings :global(.group-table > thead th:last-child) {
		width: 6rem;
	}
	@container (max-width:36rem) {
		.admin-settings :global(:is(.group-table, .grants-table)),
		.admin-settings :global(:is(.group-table, .grants-table) > tbody) {
			display: block;
		}

		.admin-settings :global(:is(.group-table, .grants-table) > thead) {
			position: absolute;
			width: 1px;
			height: 1px;
			clip-path: inset(50%);
			overflow: hidden;
		}
		.admin-settings :global(:is(.group-table, .grants-table) > tbody > tr) {
			display: grid;
			grid-template-columns: minmax(0, 1fr) auto;
			align-items: center;
			padding: var(--space-2) 0;
			border-bottom: 1px solid var(--color-border-subtle);
		}
		.admin-settings :global(:is(.group-table, .grants-table) > tbody > tr > td) {
			border: 0;
			padding: var(--space-1);
			grid-column: 1/-1;
		}
		.admin-settings
			:global(:is(.group-table, .grants-table) > tbody > tr > td:first-child:not([colspan])) {
			grid-column: 1;
		}
		.admin-settings :global(:is(.group-table, .grants-table) > tbody > tr > td.actions-cell) {
			grid-column: 2;
			grid-row: 1;
		}
		.admin-settings
			:global(
				:is(.group-table, .grants-table)
					> tbody
					> tr
					> td[data-label]:not(:first-child, .actions-cell)::before
			) {
			content: attr(data-label) ' · ';
			color: var(--color-text-secondary);
		}
	}

	.admin-settings :global(.form-card) {
		min-width: 0;
		max-height: min(85dvh, 100%);
		overflow-wrap: anywhere;
	}
	.admin-settings :global(.form-row-pair),
	.admin-settings :global(.form-row-triple) {
		grid-template-columns: repeat(auto-fit, minmax(min(100%, 11rem), 1fr));
	}
	.admin-settings :global(.toolbar-left),
	.admin-settings :global(.form-row),
	.admin-settings :global(input),
	.admin-settings :global(select),
	.admin-settings :global(textarea) {
		min-width: 0;
		max-width: 100%;
	}
	.admin-settings :global(.section-toolbar),
	.admin-settings :global(.form-actions) {
		flex-wrap: wrap;
	}

	.admin-settings {
		display: flex;
		flex-direction: column;
		gap: var(--space-2);
	}

	.admin-notice {
		display: flex;
		align-items: center;
		gap: var(--space-2);
		padding: var(--space-2_5) var(--space-3);
		border-radius: var(--radius-md);
		background: var(--color-feedback-warning-bg);
		border: 1px solid var(--color-feedback-warning-border);
		color: var(--color-feedback-warning-fg);
		font-size: var(--font-size-xs);
	}

	.admin-section {
		border: 1px solid var(--color-border-subtle);
		border-radius: var(--radius-lg);
		overflow: clip;
	}

	.section-header {
		display: flex;
		align-items: center;
		justify-content: space-between;
		width: 100%;
		padding: var(--space-3) var(--space-4);
		gap: var(--space-3);
		border: none;
		background: none;
		cursor: pointer;
		text-align: left;
		transition: background-color var(--duration-fast) var(--ease-out);
	}

	.section-header:hover {
		background: var(--color-state-hover-bg);
	}

	.section-header:focus-visible {
		outline: 2px solid var(--color-border-focus);
		outline-offset: -2px;
	}

	.section-header-text {
		display: flex;
		flex-direction: column;
		gap: var(--space-0_5);
	}

	.section-title {
		font-size: var(--font-size-sm);
		font-weight: var(--font-weight-semibold);
		color: var(--color-text-primary);
		margin: 0;
	}

	.section-desc {
		font-size: var(--font-size-xs);
		color: var(--color-text-secondary);
		margin: 0;
	}

	.chevron {
		flex-shrink: 0;
		color: var(--color-text-secondary);
		transition: transform var(--duration-fast) var(--ease-out);
	}

	.chevron.expanded {
		transform: rotate(180deg);
	}

	.section-body {
		padding: var(--space-4);
		border-top: 1px solid var(--color-border-subtle);
	}

	@media (prefers-reduced-motion: reduce) {
		.section-header,
		.chevron {
			transition: none;
		}
	}

	.navigation {
		display: flex;
		justify-content: space-between;
		align-items: center;
		flex-wrap: wrap;
		gap: var(--space-2);
		margin-block: var(--space-1);
		font-size: var(--font-size-sm);
	}
	.navigation select {
		padding: var(--space-1_5) var(--space-2);
		background: var(--color-surface-elevated);
		border: 1px solid var(--color-border);
		border-radius: var(--radius-md);
		color: var(--color-text-primary);
	}
	.navigation button {
		color: var(--color-accent-emphasis);
		cursor: pointer;
		padding-block: var(--space-1);
	}
	.navigation button:hover {
		text-decoration: underline;
	}
	.section-header[aria-expanded='true'] {
		background: var(--color-surface);
	}
	@container (min-width:46rem) {
		.section-header-text {
			display: grid;
			grid-template-columns: 13rem 1fr;
			align-items: baseline;
			gap: var(--space-3);
		}
	}
	@container (max-width:32rem) {
		.section-body,
		.section-header {
			padding: var(--space-3);
		}
	}
	.admin-settings :global(.toolbar-left) {
		flex-wrap: wrap;
		flex: 1 1 15rem;
		gap: var(--space-2);
	}
	.admin-settings :global(.toolbar-left .search-input) {
		order: -1;
		flex: 1 1 10rem;
		max-width: 20rem;
		font-size: var(--font-size-sm);
	}
	.admin-settings :global(.section-toolbar) {
		gap: var(--space-2);
	}
	.admin-settings
		:global(
			:is(
				.user-table-wrapper,
				.group-table-wrapper,
				.records-table-wrapper,
				.kb-list,
				.catalog-list,
				.table-wrapper
			)
		) {
		position: relative;
		max-height: min(62dvh, 38rem);
		overflow: auto;
		scrollbar-width: thin;
		scroll-padding-top: 2.75rem;
		border-block: 1px solid var(--color-border-subtle);
	}
	.admin-settings :global(:is(.user-table, .group-table, .grants-table, .records-table) > thead) {
		top: 0;
		z-index: 1;
		background: var(--color-surface);
	}
	.admin-settings :global(:is(.user-table, .group-table, .grants-table, .records-table) th) {
		color: var(--color-text-secondary);
		font-weight: var(--font-weight-semibold);
	}
	.admin-settings :global(.catalog-row) {
		display: grid;
		grid-template-columns: minmax(0, 1fr) auto;
		align-items: center;
		gap: var(--space-1) var(--space-3);
		padding: var(--space-3) var(--space-2);
		border-bottom: 1px solid var(--color-border-subtle);
	}
	.admin-settings :global(.catalog-row:hover),
	.admin-settings :global(.catalog-row:focus-within) {
		background: var(--color-state-hover-bg);
	}
	.admin-settings :global(.catalog-row > *) {
		min-width: 0;
		grid-column: 1/-1;
	}
	.admin-settings :global(.catalog-row > :first-child) {
		grid-column: 1;
		flex-wrap: wrap;
	}
	.admin-settings :global(.catalog-row > .catalog-actions) {
		grid-column: 2;
		grid-row: 1;
		display: flex;
		align-items: center;
	}
	.admin-settings
		:global(:is(.provider-info, .model-identity, .server-info, .server-meta, .provider-meta)) {
		flex-wrap: wrap;
		min-width: 0;
	}
	.admin-settings :global(:is(.server-meta, .provider-meta)) {
		flex-direction: row;
		gap: var(--space-1) var(--space-3);
	}
	.admin-settings :global(:is(.model-pills, .tag-pills, .tool-list, .panel-body)) {
		max-height: 14rem;
		overflow: auto;
	}
	.admin-settings :global(.config-form > .form-section + .form-section) {
		border-top: 1px solid var(--color-border-subtle);
		padding-top: var(--space-4);
	}
	.admin-settings :global(.form-hint) {
		line-height: var(--leading-relaxed);
		max-width: 76ch;
	}
	.admin-settings :global(:is(.form-overlay, .dependency) .form-card),
	.admin-settings :global(.kb-dialog) {
		overscroll-behavior: contain;
		scroll-padding-block: 4rem 5rem;
		padding: var(--space-4);
	}
	.admin-settings :global(:is(.form-overlay, .dependency, .kb-dialog) .form-title),
	.admin-settings :global(:is(.form-overlay, .dependency, .kb-dialog) .form-actions) {
		position: sticky;
		z-index: 2;
		background: var(--color-surface);
		margin-inline: calc(-1 * var(--space-4));
		padding: var(--space-3) var(--space-4);
	}
	.admin-settings :global(:is(.form-overlay, .dependency, .kb-dialog) .form-title) {
		top: calc(-1 * var(--space-4));
		margin-top: calc(-1 * var(--space-4));
		border-bottom: 1px solid var(--color-border-subtle);
	}
	.admin-settings :global(:is(.form-overlay, .dependency, .kb-dialog) .form-actions) {
		bottom: calc(-1 * var(--space-4));
		margin-bottom: calc(-1 * var(--space-4));
		border-top: 1px solid var(--color-border-subtle);
	}
	@media (max-height: 30rem) {
		.admin-settings :global(:is(.form-overlay, .dependency, .kb-dialog) .form-title),
		.admin-settings :global(:is(.form-overlay, .dependency, .kb-dialog) .form-actions) {
			position: static;
		}
	}

	@container (min-width:36.01rem) {
		.admin-settings :global(:is(.group-table, .grants-table) > thead) {
			position: sticky;
		}
	}
	@container (min-width:45.01rem) {
		.admin-settings :global(.user-table > thead) {
			position: sticky;
		}
	}
	.admin-settings :global(.records-table > thead) {
		position: sticky;
	}
	@media (pointer: coarse) {
		.admin-settings :global(.group-table > thead th:last-child) {
			width: 7.5rem;
		}
	}
	.admin-settings :global(.config-panel) {
		max-width: 50rem;
		margin-inline: auto;
	}
	.admin-settings :global(.config-panel textarea) {
		line-height: var(--leading-relaxed);
	}
	.admin-settings :global(.form-overlay .form-body > .form-row:has(.form-value)) {
		display: grid;
		grid-template-columns: minmax(5rem, 25%) minmax(0, 1fr);
		align-items: baseline;
	}

	@container (max-width:32rem) {
		.admin-settings :global(.section-toolbar .toolbar-left) {
			display: contents;
		}
		.admin-settings :global(.toolbar-left .search-input) {
			flex-basis: 100%;
			max-width: none;
		}
		.admin-settings :global(.toolbar-left .model-count) {
			white-space: nowrap;
		}
		.admin-settings :global(.section-toolbar:has(.toolbar-left) > button) {
			margin-left: auto;
		}
	}
</style>
