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
	import { shortcutStore } from '#lib/shortcuts/registry.svelte.ts';

	const isMac = typeof navigator !== 'undefined' && /Mac/.test(navigator.userAgent);

	function formatModifier(mod: string): string {
		if (mod === 'primary') return isMac ? '\u2318' : 'Ctrl';
		if (mod === 'shift') return isMac ? '\u21E7' : 'Shift';
		if (mod === 'alt') return isMac ? '\u2325' : 'Alt';
		return mod;
	}

	function formatKey(key: string): string {
		if (key === ' ') return 'Space';
		return key.toUpperCase();
	}

	const contexts = $derived(shortcutStore.getPopulatedContexts());
</script>

<div class="shortcuts-tab">
	<h2 class="section-title">Keyboard shortcuts</h2>
	<p class="section-desc">
		Reference for all available keyboard shortcuts. Press
		<kbd class="kbd">{isMac ? '\u2318' : 'Ctrl'}</kbd>
		<kbd class="kbd">/</kbd> anywhere to open this panel.
	</p>

	{#each contexts as ctx (ctx)}
		<div class="shortcut-group">
			<h3 class="group-title">{shortcutStore.contextLabels[ctx]}</h3>
			<div class="shortcut-list">
				{#each shortcutStore.getShortcutsByContext(ctx) as shortcut (shortcut.id)}
					<div class="shortcut-row">
						<span class="shortcut-label">{shortcut.label}</span>
						<div class="shortcut-keys">
							{#each shortcut.defaultBinding.modifiers as mod (mod)}
								<kbd class="kbd">{formatModifier(mod)}</kbd>
							{/each}
							<kbd class="kbd">{formatKey(shortcut.defaultBinding.key)}</kbd>
						</div>
					</div>
				{/each}
			</div>
		</div>
	{/each}
</div>

<style>
	.shortcuts-tab {
		display: flex;
		flex-direction: column;
		gap: var(--space-5);
	}

	.section-title {
		font-size: var(--font-size-base);
		font-weight: var(--font-weight-semibold);
		color: var(--color-text-primary);
		margin: 0;
	}

	.section-desc {
		font-size: var(--font-size-sm);
		color: var(--color-text-secondary);
		margin: 0;
		margin-top: calc(-1 * var(--space-3));
		display: flex;
		align-items: center;
		gap: var(--space-1);
		flex-wrap: wrap;
	}

	.shortcut-group {
		display: flex;
		flex-direction: column;
		gap: var(--space-2);
	}

	.group-title {
		font-size: var(--font-size-sm);
		font-weight: var(--font-weight-semibold);
		color: var(--color-text-secondary);
		text-transform: uppercase;
		letter-spacing: 0.05em;
		margin: 0;
	}

	.shortcut-list {
		display: flex;
		flex-direction: column;
		border: 1px solid var(--color-border-subtle);
		border-radius: var(--radius-md);
		overflow: hidden;
	}

	.shortcut-row {
		display: flex;
		align-items: center;
		justify-content: space-between;
		padding: var(--space-2_5) var(--space-4);
		gap: var(--space-3);
	}

	.shortcut-row:not(:last-child) {
		border-bottom: 1px solid var(--color-border-subtle);
	}

	.shortcut-label {
		font-size: var(--font-size-sm);
		color: var(--color-text-primary);
	}

	.shortcut-keys {
		display: flex;
		gap: var(--space-1);
		align-items: center;
		flex-shrink: 0;
	}

	.kbd {
		display: inline-flex;
		align-items: center;
		justify-content: center;
		min-width: var(--space-6);
		height: var(--space-6);
		padding: 0 var(--space-1_5);
		background: var(--color-surface-elevated);
		border: 1px solid var(--color-border-default);
		border-radius: var(--radius-sm);
		font-family: var(--font-mono);
		font-size: var(--font-size-xs);
		color: var(--color-text-secondary);
		box-shadow: 0 1px 0 var(--color-border-subtle);
	}
</style>
