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
	import { onDestroy, onMount, untrack } from 'svelte';
	import { AdminCatalogs } from '#lib/admin/catalogs.ts';
	import { SvelteSet } from 'svelte/reactivity';
	import ModelManagement from './admin/ModelManagement.svelte';
	import ProviderManagement from './admin/ProviderManagement.svelte';
	import FederationProviders from './admin/FederationProviders.svelte';
	import UserManagement from './admin/UserManagement.svelte';
	import ToolServers from './admin/ToolServers.svelte';
	import ContextEngineTelemetry from './admin/ContextEngineTelemetry.svelte';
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
	let modelsButton: HTMLButtonElement | undefined;
	let providersButton: HTMLButtonElement | undefined;
	onMount(() => {
		const button =
			target === 'providers' ? providersButton : target === 'models' ? modelsButton : undefined;
		button?.focus({ preventScroll: true });
		button?.scrollIntoView({ block: 'center' });
	});
	const catalogs = new AdminCatalogs();
	onDestroy(catalogs.dispose);
	let expandedSections = new SvelteSet([
		'models',
		...(untrack(() => target) === 'providers' ? ['providers'] : [])
	]);

	function toggleSection(id: string) {
		if (expandedSections.has(id)) {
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

	<div class="admin-section">
		<button
			type="button"
			class="section-header"
			bind:this={modelsButton}
			onclick={() => toggleSection('models')}
			aria-expanded={expandedSections.has('models')}
		>
			<div class="section-header-text">
				<h3 class="section-title">Model Management</h3>
				<p class="section-desc">Register, configure, and manage available AI models</p>
			</div>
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
				class:expanded={expandedSections.has('models')}
				aria-hidden="true"
			>
				<polyline points="6 9 12 15 18 9" />
			</svg>
		</button>
		{#if expandedSections.has('models')}
			<div class="section-body">
				<ModelManagement {catalogs} />
			</div>
		{/if}
	</div>

	<div class="admin-section">
		<button
			type="button"
			class="section-header"
			bind:this={providersButton}
			onclick={() => toggleSection('providers')}
			aria-expanded={expandedSections.has('providers')}
		>
			<div class="section-header-text">
				<h3 class="section-title">LLM Providers</h3>
				<p class="section-desc">Configure API connections to language model providers</p>
			</div>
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
				class:expanded={expandedSections.has('providers')}
				aria-hidden="true"
			>
				<polyline points="6 9 12 15 18 9" />
			</svg>
		</button>
		{#if expandedSections.has('providers')}
			<div class="section-body">
				<ProviderManagement {catalogs} />
			</div>
		{/if}
	</div>

	<div class="admin-section">
		<button
			type="button"
			class="section-header"
			onclick={() => toggleSection('federation')}
			aria-expanded={expandedSections.has('federation')}
		>
			<div class="section-header-text">
				<h3 class="section-title">Federation Providers</h3>
				<p class="section-desc">Configure SSO identity providers (OIDC, SAML)</p>
			</div>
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
				class:expanded={expandedSections.has('federation')}
				aria-hidden="true"
			>
				<polyline points="6 9 12 15 18 9" />
			</svg>
		</button>
		{#if expandedSections.has('federation')}
			<div class="section-body">
				<FederationProviders />
			</div>
		{/if}
	</div>

	<div class="admin-section">
		<button
			type="button"
			class="section-header"
			onclick={() => toggleSection('users')}
			aria-expanded={expandedSections.has('users')}
		>
			<div class="section-header-text">
				<h3 class="section-title">User Management</h3>
				<p class="section-desc">Unlock accounts and view user configuration</p>
			</div>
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
				class:expanded={expandedSections.has('users')}
				aria-hidden="true"
			>
				<polyline points="6 9 12 15 18 9" />
			</svg>
		</button>
		{#if expandedSections.has('users')}
			<div class="section-body">
				<UserManagement />
			</div>
		{/if}
	</div>

	<div class="admin-section">
		<button
			type="button"
			class="section-header"
			onclick={() => toggleSection('groups')}
			aria-expanded={expandedSections.has('groups')}
		>
			<div class="section-header-text">
				<h3 class="section-title">Group Management</h3>
				<p class="section-desc">Create and manage user groups, assign members</p>
			</div>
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
				class:expanded={expandedSections.has('groups')}
				aria-hidden="true"
			>
				<polyline points="6 9 12 15 18 9" />
			</svg>
		</button>
		{#if expandedSections.has('groups')}
			<div class="section-body">
				<GroupManagement {catalogs} />
			</div>
		{/if}
	</div>

	<div class="admin-section">
		<button
			type="button"
			class="section-header"
			onclick={() => toggleSection('permissions')}
			aria-expanded={expandedSections.has('permissions')}
		>
			<div class="section-header-text">
				<h3 class="section-title">Permission Management</h3>
				<p class="section-desc">Grant and revoke permissions for users and groups</p>
			</div>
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
				class:expanded={expandedSections.has('permissions')}
				aria-hidden="true"
			>
				<polyline points="6 9 12 15 18 9" />
			</svg>
		</button>
		{#if expandedSections.has('permissions')}
			<div class="section-body">
				<PermissionManagement {catalogs} />
			</div>
		{/if}
	</div>

	<div class="admin-section">
		<button
			type="button"
			class="section-header"
			onclick={() => toggleSection('toolservers')}
			aria-expanded={expandedSections.has('toolservers')}
		>
			<div class="section-header-text">
				<h3 class="section-title">Tool Servers</h3>
				<p class="section-desc">Manage external tool server connections (MCP)</p>
			</div>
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
				class:expanded={expandedSections.has('toolservers')}
				aria-hidden="true"
			>
				<polyline points="6 9 12 15 18 9" />
			</svg>
		</button>
		{#if expandedSections.has('toolservers')}
			<div class="section-body">
				<ToolServers />
			</div>
		{/if}
	</div>

	<div class="admin-section">
		<button
			type="button"
			class="section-header"
			onclick={() => toggleSection('background-tasks')}
			aria-expanded={expandedSections.has('background-tasks')}
		>
			<div class="section-header-text">
				<h3 class="section-title">Background Tasks</h3>
				<p class="section-desc">Configure auto-titling, task models, and generation parameters</p>
			</div>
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
				class:expanded={expandedSections.has('background-tasks')}
				aria-hidden="true"
			>
				<polyline points="6 9 12 15 18 9" />
			</svg>
		</button>
		{#if expandedSections.has('background-tasks')}
			<div class="section-body">
				<BackgroundTasksConfig />
			</div>
		{/if}
	</div>

	<div class="admin-section">
		<button
			type="button"
			class="section-header"
			onclick={() => toggleSection('system-prompt')}
			aria-expanded={expandedSections.has('system-prompt')}
		>
			<div class="section-header-text">
				<h3 class="section-title">System Prompt</h3>
				<p class="section-desc">
					Configure tenant default instructions and thread override behavior
				</p>
			</div>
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
				class:expanded={expandedSections.has('system-prompt')}
				aria-hidden="true"
			>
				<polyline points="6 9 12 15 18 9" />
			</svg>
		</button>
		{#if expandedSections.has('system-prompt')}
			<div class="section-body">
				<SystemPromptConfig /><ResponsePreferences />
			</div>
		{/if}
	</div>

	<div class="admin-section">
		<button
			type="button"
			class="section-header"
			onclick={() => toggleSection('personal-memory')}
			aria-expanded={expandedSections.has('personal-memory')}
		>
			<div class="section-header-text">
				<h3 class="section-title">Personal Memory</h3>
				<p class="section-desc">Manage memory extraction, injection, and retrieval settings</p>
			</div>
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
				class:expanded={expandedSections.has('personal-memory')}
				aria-hidden="true"
			>
				<polyline points="6 9 12 15 18 9" />
			</svg>
		</button>
		{#if expandedSections.has('personal-memory')}
			<div class="section-body">
				<PersonalMemoryConfig />
			</div>
		{/if}
	</div>

	<div class="admin-section">
		<button
			type="button"
			class="section-header"
			onclick={() => toggleSection('personal-tool-servers')}
			aria-expanded={expandedSections.has('personal-tool-servers')}
		>
			<div class="section-header-text">
				<h3 class="section-title">Personal Tool Servers</h3>
				<p class="section-desc">
					Control user-managed MCP server access, trust, and audit visibility
				</p>
			</div>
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
				class:expanded={expandedSections.has('personal-tool-servers')}
				aria-hidden="true"
			>
				<polyline points="6 9 12 15 18 9" />
			</svg>
		</button>
		{#if expandedSections.has('personal-tool-servers')}
			<div class="section-body">
				<PersonalToolServersConfig />
			</div>
		{/if}
	</div>

	<div class="admin-section">
		<button
			type="button"
			class="section-header"
			onclick={() => toggleSection('web-search')}
			aria-expanded={expandedSections.has('web-search')}
		>
			<div class="section-header-text">
				<h3 class="section-title">Web Search</h3>
				<p class="section-desc">
					Configure web search providers, activation modes, and result limits
				</p>
			</div>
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
				class:expanded={expandedSections.has('web-search')}
				aria-hidden="true"
			>
				<polyline points="6 9 12 15 18 9" />
			</svg>
		</button>
		{#if expandedSections.has('web-search')}
			<div class="section-body">
				<WebSearchConfig />
			</div>
		{/if}
	</div>

	<div class="admin-section">
		<button
			type="button"
			class="section-header"
			onclick={() => toggleSection('image-generation')}
			aria-expanded={expandedSections.has('image-generation')}
		>
			<div class="section-header-text">
				<h3 class="section-title">Image Generation</h3>
				<p class="section-desc">Configure image generation providers, quotas, and safety filters</p>
			</div>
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
				class:expanded={expandedSections.has('image-generation')}
				aria-hidden="true"
			>
				<polyline points="6 9 12 15 18 9" />
			</svg>
		</button>
		{#if expandedSections.has('image-generation')}
			<div class="section-body">
				<ImageGenerationConfig />
			</div>
		{/if}
	</div>

	<div class="admin-section">
		<button
			type="button"
			class="section-header"
			onclick={() => toggleSection('speech-to-text')}
			aria-expanded={expandedSections.has('speech-to-text')}
		>
			<div class="section-header-text">
				<h3 class="section-title">Speech-to-Text</h3>
				<p class="section-desc">Configure voice dictation via Whisper-compatible providers</p>
			</div>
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
				class:expanded={expandedSections.has('speech-to-text')}
				aria-hidden="true"
			>
				<polyline points="6 9 12 15 18 9" />
			</svg>
		</button>
		{#if expandedSections.has('speech-to-text')}
			<div class="section-body">
				<SpeechToTextConfig />
			</div>
		{/if}
	</div>

	<div class="admin-section">
		<button
			type="button"
			class="section-header"
			onclick={() => toggleSection('knowledge-base')}
			aria-expanded={expandedSections.has('knowledge-base')}
		>
			<div class="section-header-text">
				<h3 class="section-title">Knowledge Base</h3>
				<p class="section-desc">Manage organization-wide shared document collections</p>
			</div>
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
				class:expanded={expandedSections.has('knowledge-base')}
				aria-hidden="true"
			>
				<polyline points="6 9 12 15 18 9" />
			</svg>
		</button>
		{#if expandedSections.has('knowledge-base')}
			<div class="section-body">
				<KnowledgeBase />
			</div>
		{/if}
	</div>

	<div class="admin-section">
		<button
			type="button"
			class="section-header"
			onclick={() => toggleSection('telemetry')}
			aria-expanded={expandedSections.has('telemetry')}
		>
			<div class="section-header-text">
				<h3 class="section-title">Context Engine</h3>
				<p class="section-desc">
					Context assembly telemetry and performance metrics. The engine is enabled by default and
					manages token budgets, compression thresholds, and content prioritization.
				</p>
			</div>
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
				class:expanded={expandedSections.has('telemetry')}
				aria-hidden="true"
			>
				<polyline points="6 9 12 15 18 9" />
			</svg>
		</button>
		{#if expandedSections.has('telemetry')}
			<div class="section-body">
				<ContextEngineTelemetry />
			</div>
		{/if}
	</div>
</div>

<style>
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
		gap: var(--space-4);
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
		overflow: hidden;
	}

	.section-header {
		display: flex;
		align-items: center;
		justify-content: space-between;
		width: 100%;
		padding: var(--space-3) var(--space-4);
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
		color: var(--color-text-tertiary);
		margin: 0;
	}

	.chevron {
		flex-shrink: 0;
		color: var(--color-text-tertiary);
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
</style>
