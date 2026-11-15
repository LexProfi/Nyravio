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

	interface Props {
		onsearch?: () => void;
		onprojects?: () => void;
		onsettings?: () => void;
		onchat?: () => void;
	}

	let { onsearch, onprojects, onsettings, onchat }: Props = $props();

	const activeTab = $derived.by(() => {
		const path = page.url.pathname;
		if (path.startsWith('/settings')) return 'settings';
		if (path.startsWith('/projects')) return 'projects';
		if (path.startsWith('/collections')) return 'projects';
		return 'chat';
	});
</script>

<nav class="bottom-tab-bar" aria-label="Main navigation">
	<button
		class="tab-item"
		class:active={activeTab === 'chat'}
		onclick={onchat}
		aria-current={activeTab === 'chat' ? 'page' : undefined}
	>
		<svg
			aria-hidden="true"
			width="24"
			height="24"
			viewBox="0 0 24 24"
			fill="none"
			stroke="currentColor"
			stroke-width="1.5"
			stroke-linecap="round"
			stroke-linejoin="round"
		>
			<path d="M21 15a2 2 0 0 1-2 2H7l-4 4V5a2 2 0 0 1 2-2h14a2 2 0 0 1 2 2z" />
		</svg>
		<span class="tab-label">Chat</span>
	</button>

	<button class="tab-item" onclick={onsearch}>
		<svg
			aria-hidden="true"
			width="24"
			height="24"
			viewBox="0 0 24 24"
			fill="none"
			stroke="currentColor"
			stroke-width="1.5"
			stroke-linecap="round"
			stroke-linejoin="round"
		>
			<circle cx="11" cy="11" r="8" />
			<path d="m21 21-4.3-4.3" />
		</svg>
		<span class="tab-label">Search</span>
	</button>

	<button
		class="tab-item"
		class:active={activeTab === 'projects'}
		onclick={onprojects}
		aria-current={activeTab === 'projects' ? 'page' : undefined}
	>
		<svg
			aria-hidden="true"
			width="24"
			height="24"
			viewBox="0 0 24 24"
			fill="none"
			stroke="currentColor"
			stroke-width="1.5"
			stroke-linecap="round"
			stroke-linejoin="round"
		>
			<path d="M22 19a2 2 0 0 1-2 2H4a2 2 0 0 1-2-2V5a2 2 0 0 1 2-2h5l2 3h9a2 2 0 0 1 2 2z" />
		</svg>
		<span class="tab-label">Projects</span>
	</button>

	<button
		class="tab-item"
		class:active={activeTab === 'settings'}
		onclick={onsettings}
		aria-current={activeTab === 'settings' ? 'page' : undefined}
	>
		<svg
			aria-hidden="true"
			width="24"
			height="24"
			viewBox="0 0 24 24"
			fill="none"
			stroke="currentColor"
			stroke-width="1.5"
			stroke-linecap="round"
			stroke-linejoin="round"
		>
			<circle cx="12" cy="12" r="3" />
			<path
				d="M19.4 15a1.65 1.65 0 0 0 .33 1.82l.06.06a2 2 0 0 1 0 2.83 2 2 0 0 1-2.83 0l-.06-.06a1.65 1.65 0 0 0-1.82-.33 1.65 1.65 0 0 0-1 1.51V21a2 2 0 0 1-2 2 2 2 0 0 1-2-2v-.09A1.65 1.65 0 0 0 9 19.4a1.65 1.65 0 0 0-1.82.33l-.06.06a2 2 0 0 1-2.83 0 2 2 0 0 1 0-2.83l.06-.06A1.65 1.65 0 0 0 4.68 15a1.65 1.65 0 0 0-1.51-1H3a2 2 0 0 1-2-2 2 2 0 0 1 2-2h.09A1.65 1.65 0 0 0 4.6 9a1.65 1.65 0 0 0-.33-1.82l-.06-.06a2 2 0 0 1 0-2.83 2 2 0 0 1 2.83 0l.06.06A1.65 1.65 0 0 0 9 4.68a1.65 1.65 0 0 0 1-1.51V3a2 2 0 0 1 2-2 2 2 0 0 1 2 2v.09a1.65 1.65 0 0 0 1 1.51 1.65 1.65 0 0 0 1.82-.33l.06-.06a2 2 0 0 1 2.83 0 2 2 0 0 1 0 2.83l-.06.06A1.65 1.65 0 0 0 19.4 9a1.65 1.65 0 0 0 1.51 1H21a2 2 0 0 1 2 2 2 2 0 0 1-2 2h-.09a1.65 1.65 0 0 0-1.51 1z"
			/>
		</svg>
		<span class="tab-label">Settings</span>
	</button>
</nav>

<style>
	.bottom-tab-bar {
		display: flex;
		align-items: center;
		justify-content: space-around;
		position: fixed;
		bottom: 0;
		left: 0;
		right: 0;
		z-index: var(--z-sticky, 10);
		height: calc(56px + env(safe-area-inset-bottom, 0px));
		padding-bottom: env(safe-area-inset-bottom, 0px);
		padding-left: env(safe-area-inset-left, 0px);
		padding-right: env(safe-area-inset-right, 0px);
		background-color: var(--color-surface);
		border-top: 1px solid var(--color-border);
		-webkit-backdrop-filter: blur(8px);
		backdrop-filter: blur(8px);
	}

	.tab-item {
		display: flex;
		flex-direction: column;
		align-items: center;
		justify-content: center;
		gap: 2px;
		flex: 1;
		height: 100%;
		min-width: 0;
		padding: 4px 0;
		border: none;
		background: none;
		color: var(--color-text-tertiary);
		cursor: pointer;
		-webkit-tap-highlight-color: transparent;
		transition: color var(--duration-fast, 100ms) ease;
	}

	.tab-item:active {
		opacity: 0.7;
	}

	.tab-item.active {
		color: var(--color-accent);
	}

	.tab-item:focus-visible {
		outline: 2px solid var(--color-border-focus);
		outline-offset: -2px;
		border-radius: var(--radius-sm, 4px);
	}

	.tab-label {
		font-size: 10px;
		font-weight: 500;
		line-height: 1;
		letter-spacing: 0.02em;
	}
</style>
