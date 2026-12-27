/*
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
 */

import { SvelteMap, SvelteSet } from 'svelte/reactivity';
import type { ShortcutDefinition, ShortcutContext, KeyCombo } from './types.ts';
import { registerSessionStore } from '#lib/session/registry.ts';

/** System-reserved key combos that cannot be rebound (browser-level shortcuts). */
const SYSTEM_RESERVED: readonly string[] = [
	'primary+c',
	'primary+v',
	'primary+x',
	'primary+z',
	'primary+a',
	'primary+w',
	'primary+t',
	'primary+l',
	'primary+shift+t',
	'primary+shift+n',
	'primary+shift+j',
	'primary+shift+i'
];

const DEFAULT_SHORTCUTS: readonly ShortcutDefinition[] = [
	{
		id: 'new-conversation',
		label: 'New conversation',
		context: 'global',
		defaultBinding: { key: 'n', modifiers: ['primary'] },
		rebindable: true
	},
	{
		id: 'toggle-sidebar',
		label: 'Toggle sidebar',
		context: 'global',
		defaultBinding: { key: 'b', modifiers: ['primary'] },
		rebindable: true
	},
	{
		id: 'go-to-settings',
		label: 'Open settings',
		context: 'global',
		defaultBinding: { key: ',', modifiers: ['primary'] },
		rebindable: true
	},
	{
		id: 'open-palette',
		label: 'Open command palette',
		context: 'global',
		defaultBinding: { key: 'k', modifiers: ['primary'] },
		rebindable: true
	},
	{
		id: 'show-shortcuts',
		label: 'Show keyboard shortcuts',
		context: 'global',
		defaultBinding: { key: '/', modifiers: ['primary'] },
		rebindable: true
	},
	{
		id: 'find-in-chat',
		label: 'Find in conversation',
		context: 'chat',
		defaultBinding: { key: 'f', modifiers: ['primary'] },
		rebindable: true
	},
	{
		id: 'focus-chat-input',
		label: 'Focus chat input',
		context: 'chat',
		defaultBinding: { key: 'j', modifiers: ['primary'] },
		rebindable: true
	},
	{
		id: 'stop-generation',
		label: 'Stop generation',
		context: 'chat',
		defaultBinding: { key: 's', modifiers: ['primary', 'shift'] },
		rebindable: true
	},
	{
		id: 'regenerate-response',
		label: 'Regenerate last response',
		context: 'chat',
		defaultBinding: { key: 'r', modifiers: ['primary', 'shift'] },
		rebindable: true
	},
	{
		id: 'open-search',
		label: 'Search conversations',
		context: 'global',
		defaultBinding: { key: 'k', modifiers: ['primary', 'shift'] },
		rebindable: true
	},
	{
		id: 'toggle-canvas',
		label: 'Toggle artifact canvas',
		context: 'global',
		defaultBinding: { key: 'a', modifiers: ['primary', 'shift'] },
		rebindable: true
	},
	{
		id: 'next-artifact',
		label: 'Next artifact',
		context: 'canvas',
		defaultBinding: { key: ']', modifiers: ['primary'] },
		rebindable: true
	},
	{
		id: 'previous-artifact',
		label: 'Previous artifact',
		context: 'canvas',
		defaultBinding: { key: '[', modifiers: ['primary'] },
		rebindable: true
	},
	{
		id: 'copy-artifact',
		label: 'Copy artifact content',
		context: 'canvas',
		defaultBinding: { key: 'c', modifiers: ['primary', 'shift'] },
		rebindable: true
	},
	{
		id: 'download-artifact',
		label: 'Download artifact',
		context: 'canvas',
		defaultBinding: { key: 'd', modifiers: ['primary', 'shift'] },
		rebindable: true
	},
	{
		id: 'toggle-canvas-fullscreen',
		label: 'Toggle canvas fullscreen',
		context: 'canvas',
		defaultBinding: { key: 'f', modifiers: ['primary', 'shift'] },
		rebindable: true
	},
	{
		id: 'toggle-diff-view',
		label: 'Toggle diff view',
		context: 'canvas',
		defaultBinding: { key: 'd', modifiers: ['primary', 'alt'] },
		rebindable: true
	},
	{
		id: 'toggle-dictation',
		label: 'Toggle dictation',
		context: 'chat',
		defaultBinding: { key: 'v', modifiers: ['primary', 'shift'] },
		rebindable: true
	}
];

const CONTEXT_LABELS: Record<ShortcutContext, string> = {
	global: 'Global',
	chat: 'Chat',
	sidebar: 'Sidebar',
	canvas: 'Canvas'
};

let activeContext: ShortcutContext = $state('global');
const supplementaryContexts = new SvelteSet<ShortcutContext>();
const actionHandlers = new SvelteMap<string, () => void>();
const customBindings = new SvelteMap<string, KeyCombo>();

function comboKey(combo: KeyCombo): string {
	const mods = [...combo.modifiers].sort().join('+');
	return mods ? `${mods}+${combo.key.toLowerCase()}` : combo.key.toLowerCase();
}

export const shortcutStore = {
	get shortcuts(): readonly ShortcutDefinition[] {
		return DEFAULT_SHORTCUTS;
	},

	get activeContext(): ShortcutContext {
		return activeContext;
	},

	get contextLabels(): Record<ShortcutContext, string> {
		return CONTEXT_LABELS;
	},

	get customBindings(): ReadonlyMap<string, KeyCombo> {
		return customBindings;
	},

	setActiveContext(ctx: ShortcutContext): void {
		activeContext = ctx;
	},

	getBinding(shortcutId: string): KeyCombo | undefined {
		const custom = customBindings.get(shortcutId);
		if (custom) return custom;
		const def = DEFAULT_SHORTCUTS.find((s) => s.id === shortcutId);
		return def?.defaultBinding;
	},

	setCustomBinding(shortcutId: string, combo: KeyCombo): void {
		customBindings.set(shortcutId, combo);
	},

	resetBinding(shortcutId: string): void {
		customBindings.delete(shortcutId);
	},

	resetAllBindings(): void {
		customBindings.clear();
	},

	hasCustomBinding(shortcutId: string): boolean {
		return customBindings.has(shortcutId);
	},

	/**
	 * Returns the shortcut ID that currently uses the given combo, if any.
	 */
	findConflict(combo: KeyCombo, excludeId?: string): string | undefined {
		const key = comboKey(combo);
		for (const def of DEFAULT_SHORTCUTS) {
			if (excludeId && def.id === excludeId) continue;
			const binding = customBindings.get(def.id) ?? def.defaultBinding;
			if (comboKey(binding) === key) return def.id;
		}
		return undefined;
	},

	isSystemReserved(combo: KeyCombo): boolean {
		return SYSTEM_RESERVED.includes(comboKey(combo));
	},

	restoreBindings(raw: string | null) {
		let bindings: Record<string, KeyCombo> = {};
		try {
			const parsed = JSON.parse(raw || '{}');
			if (parsed && typeof parsed === 'object') bindings = parsed;
		} catch {
			/* Invalid legacy settings use built-in bindings. */
		}
		this.loadCustomBindings(bindings);
	},
	loadCustomBindings(bindings: Record<string, KeyCombo>): void {
		customBindings.clear();
		for (const [id, combo] of Object.entries(bindings)) {
			if (
				DEFAULT_SHORTCUTS.some((s) => s.id === id) &&
				typeof combo?.key === 'string' &&
				Array.isArray(combo.modifiers) &&
				combo.modifiers.every((m: string) => ['primary', 'shift', 'alt'].includes(m))
			) {
				customBindings.set(id, combo);
			}
		}
	},

	exportCustomBindings(): Record<string, KeyCombo> {
		const result: Record<string, KeyCombo> = {};
		for (const [id, combo] of customBindings) {
			result[id] = combo;
		}
		return result;
	},

	addSupplementaryContext(ctx: ShortcutContext): void {
		supplementaryContexts.add(ctx);
	},

	removeSupplementaryContext(ctx: ShortcutContext): void {
		supplementaryContexts.delete(ctx);
	},

	getActiveShortcuts(): readonly ShortcutDefinition[] {
		return DEFAULT_SHORTCUTS.filter(
			(s) =>
				s.context === 'global' ||
				s.context === activeContext ||
				supplementaryContexts.has(s.context)
		);
	},

	getShortcutsByContext(ctx: ShortcutContext): readonly ShortcutDefinition[] {
		return DEFAULT_SHORTCUTS.filter((s) => s.context === ctx);
	},

	getPopulatedContexts(): ShortcutContext[] {
		const contexts = new SvelteSet<ShortcutContext>();
		for (const s of DEFAULT_SHORTCUTS) {
			contexts.add(s.context);
		}
		return Array.from(contexts);
	},

	registerAction(id: string, handler: () => void): void {
		actionHandlers.set(id, handler);
	},

	unregisterAction(id: string): void {
		actionHandlers.delete(id);
	},

	executeAction(id: string): boolean {
		const handler = actionHandlers.get(id);
		if (!handler) return false;
		handler();
		return true;
	},

	clearOnLogout(): void {
		actionHandlers.clear();
		supplementaryContexts.clear();
		customBindings.clear();
		activeContext = 'global';
	}
};

registerSessionStore(shortcutStore.clearOnLogout);
