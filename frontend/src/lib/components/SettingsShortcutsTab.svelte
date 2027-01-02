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
	import { preferencesStore } from '#lib/stores/preferences.svelte.ts';
	import type { KeyCombo, ModifierKey } from '#lib/shortcuts/types.ts';
	import { toast } from 'svelte-sonner';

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

	let listeningId: string | null = $state(null);
	let conflictInfo: { shortcutId: string; conflictId: string; combo: KeyCombo } | null =
		$state(null);

	const contexts = $derived(shortcutStore.getPopulatedContexts());

	function startListening(shortcutId: string) {
		conflictInfo = null;
		listeningId = shortcutId;
	}

	function cancelListening() {
		listeningId = null;
		conflictInfo = null;
	}

	function handleKeydown(e: KeyboardEvent) {
		if (!listeningId) return;

		if (e.key === 'Escape') {
			cancelListening();
			return;
		}

		// Ignore bare modifier keys
		if (['Control', 'Meta', 'Shift', 'Alt'].includes(e.key)) return;

		e.preventDefault();
		e.stopPropagation();

		const modifiers: ModifierKey[] = [];
		if (e.metaKey || e.ctrlKey) modifiers.push('primary');
		if (e.shiftKey) modifiers.push('shift');
		if (e.altKey) modifiers.push('alt');

		if (modifiers.length === 0) return;

		const combo: KeyCombo = { key: e.key.toLowerCase(), modifiers };

		if (shortcutStore.isSystemReserved(combo)) {
			toast.error('This key combination is reserved by the system');
			return;
		}

		const conflict = shortcutStore.findConflict(combo, listeningId);
		if (conflict) {
			conflictInfo = { shortcutId: listeningId, conflictId: conflict, combo };
			return;
		}

		applyBinding(listeningId, combo);
	}

	function applyBinding(shortcutId: string, combo: KeyCombo) {
		shortcutStore.setCustomBinding(shortcutId, combo);
		listeningId = null;
		conflictInfo = null;
		persistBindings();
	}

	function resolveConflict() {
		if (!conflictInfo) return;
		shortcutStore.resetBinding(conflictInfo.conflictId);
		applyBinding(conflictInfo.shortcutId, conflictInfo.combo);
	}

	function resetBinding(shortcutId: string) {
		shortcutStore.resetBinding(shortcutId);
		persistBindings();
	}

	function resetAll() {
		shortcutStore.resetAllBindings();
		persistBindings();
		toast.success('All shortcuts reset to defaults');
	}

	function persistBindings() {
		const bindings = shortcutStore.exportCustomBindings();
		void preferencesStore.update({ customKeybindings: JSON.stringify(bindings) });
	}

	function getConflictLabel(id: string): string {
		const def = shortcutStore.shortcuts.find((s) => s.id === id);
		return def?.label ?? id;
	}
</script>

<svelte:window onkeydown={handleKeydown} />

<div class="shortcuts-tab">
	<div class="shortcuts-header">
		<div>
			<h2 class="section-title">Keyboard shortcuts</h2>
			<p class="section-desc">
				Click a shortcut to rebind it. Press
				<kbd class="kbd">{isMac ? '\u2318' : 'Ctrl'}</kbd>
				<kbd class="kbd">/</kbd> anywhere to open this panel.
			</p>
		</div>
		{#if shortcutStore.customBindings.size > 0}
			<button type="button" class="reset-all-btn" onclick={resetAll}>Reset all</button>
		{/if}
	</div>

	{#each contexts as ctx (ctx)}
		<div class="shortcut-group">
			<h3 class="group-title">{shortcutStore.contextLabels[ctx]}</h3>
			<div class="shortcut-list">
				{#each shortcutStore.getShortcutsByContext(ctx) as shortcut (shortcut.id)}
					{@const binding = shortcutStore.getBinding(shortcut.id) ?? shortcut.defaultBinding}
					{@const isCustom = shortcutStore.hasCustomBinding(shortcut.id)}
					{@const isListening = listeningId === shortcut.id}
					<div class="shortcut-row" class:shortcut-row-listening={isListening}>
						<span class="shortcut-label">{shortcut.label}</span>
						<div class="shortcut-actions">
							{#if isListening}
								<span class="listening-label">Press a key combination...</span>
								<button
									type="button"
									class="cancel-btn"
									onclick={cancelListening}
									aria-label="Cancel rebinding"
								>
									Cancel
								</button>
							{:else}
								<button
									type="button"
									class="shortcut-keys"
									class:shortcut-keys-custom={isCustom}
									onclick={() => startListening(shortcut.id)}
									aria-label="Click to rebind {shortcut.label}"
								>
									{#each binding.modifiers as mod (mod)}
										<kbd class="kbd">{formatModifier(mod)}</kbd>
									{/each}
									<kbd class="kbd">{formatKey(binding.key)}</kbd>
								</button>
								{#if isCustom}
									<button
										type="button"
										class="reset-btn"
										onclick={() => resetBinding(shortcut.id)}
										aria-label="Reset {shortcut.label} to default"
										title="Reset to default"
									>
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
											<path d="M3 12a9 9 0 1 0 9-9 9.75 9.75 0 0 0-6.74 2.74L3 8" />
											<path d="M3 3v5h5" />
										</svg>
									</button>
								{/if}
							{/if}
						</div>
					</div>
					{#if conflictInfo && conflictInfo.shortcutId === shortcut.id}
						<div class="conflict-bar">
							<span class="conflict-text">
								Conflicts with "{getConflictLabel(conflictInfo.conflictId)}"
							</span>
							<button type="button" class="conflict-btn" onclick={resolveConflict}>
								Reassign
							</button>
							<button type="button" class="conflict-btn" onclick={cancelListening}> Cancel </button>
						</div>
					{/if}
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

	.shortcuts-header {
		flex-wrap: wrap;
		display: flex;
		align-items: flex-start;
		justify-content: space-between;
		gap: var(--space-3);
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
		margin: var(--space-1) 0 0;
		line-height: var(--leading-relaxed);
	}

	.reset-all-btn {
		padding: var(--space-1) var(--space-3);
		font-size: var(--font-size-xs);
		font-family: var(--font-sans);
		color: var(--color-text-secondary);
		background: none;
		border: 1px solid var(--color-border-default);
		border-radius: var(--radius-md);
		cursor: pointer;
		white-space: nowrap;
		transition: background-color var(--duration-fast) var(--ease-out);
	}

	.reset-all-btn:hover {
		background: var(--color-state-hover-bg);
		color: var(--color-text-primary);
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
		flex-wrap: wrap;
		display: flex;
		align-items: center;
		justify-content: space-between;
		padding: var(--space-2_5) var(--space-4);
		gap: var(--space-3);
	}

	.shortcut-row:not(:last-child) {
		border-bottom: 1px solid var(--color-border-subtle);
	}

	.shortcut-row-listening {
		background: var(--color-accent-subtle-bg);
	}

	.shortcut-label {
		font-size: var(--font-size-sm);
		color: var(--color-text-primary);
	}

	.shortcut-actions {
		flex-wrap: wrap;
		max-width: 100%;
		display: flex;
		gap: var(--space-2);
		align-items: center;
		flex-shrink: 0;
	}

	.shortcut-keys {
		flex-wrap: wrap;
		max-width: 100%;
		display: flex;
		gap: var(--space-1);
		align-items: center;
		flex-shrink: 0;
		background: none;
		border: 1px solid transparent;
		border-radius: var(--radius-sm);
		padding: var(--space-0_5);
		cursor: pointer;
		transition: border-color var(--duration-fast) var(--ease-out);
	}

	.shortcut-keys:hover {
		border-color: var(--color-border-default);
	}

	.shortcut-keys-custom {
		border-color: var(--color-accent-base);
	}

	.listening-label {
		font-size: var(--font-size-sm);
		color: var(--color-accent-emphasis);
		font-style: italic;
	}

	.cancel-btn {
		font-size: var(--font-size-xs);
		font-family: var(--font-sans);
		color: var(--color-text-tertiary);
		background: none;
		border: none;
		cursor: pointer;
		padding: var(--space-0_5) var(--space-1);
	}

	.cancel-btn:hover {
		color: var(--color-text-primary);
	}

	.reset-btn {
		display: inline-flex;
		align-items: center;
		justify-content: center;
		width: var(--space-6);
		height: var(--space-6);
		padding: 0;
		background: none;
		border: none;
		border-radius: var(--radius-sm);
		color: var(--color-text-tertiary);
		cursor: pointer;
		transition: color var(--duration-fast) var(--ease-out);
	}

	.reset-btn:hover {
		color: var(--color-text-primary);
	}

	.conflict-bar {
		flex-wrap: wrap;
		display: flex;
		align-items: center;
		gap: var(--space-2);
		padding: var(--space-2) var(--space-4);
		background: var(--color-feedback-warning-bg);
		border-bottom: 1px solid var(--color-border-subtle);
		font-size: var(--font-size-xs);
	}

	.conflict-text {
		color: var(--color-feedback-warning-fg);
		flex: 1;
	}

	.conflict-btn {
		font-size: var(--font-size-xs);
		font-family: var(--font-sans);
		padding: var(--space-0_5) var(--space-2);
		border: 1px solid var(--color-border-default);
		border-radius: var(--radius-sm);
		background: var(--color-surface);
		color: var(--color-text-secondary);
		cursor: pointer;
	}

	.conflict-btn:hover {
		background: var(--color-state-hover-bg);
		color: var(--color-text-primary);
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
	@container (min-width:48rem) {
		.shortcut-group {
			display: grid;
			grid-template-columns: 30% minmax(0, 1fr);
			gap: var(--space-6);
			align-items: start;
		}
		.group-title {
			padding-top: var(--space-3);
			font-size: var(--font-size-sm);
			text-transform: none;
			letter-spacing: normal;
			color: var(--color-text-primary);
		}
	}
	@container (max-width:32rem) {
		.shortcut-row {
			padding: var(--space-2);
			gap: var(--space-1);
		}
		.shortcut-actions {
			margin-left: auto;
		}
	}
</style>
