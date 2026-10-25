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

import { describe, it, expect, beforeEach, vi } from 'vitest';

describe('shortcutStore', () => {
	beforeEach(() => {
		vi.resetModules();
	});

	async function loadStore() {
		const mod = await import('../registry.svelte');
		return mod.shortcutStore;
	}

	it('exposes a non-empty list of default shortcuts', async () => {
		const store = await loadStore();
		expect(store.shortcuts.length).toBeGreaterThan(0);
	});

	it('defaults activeContext to global', async () => {
		const store = await loadStore();
		expect(store.activeContext).toBe('global');
	});

	it('setActiveContext changes the active context', async () => {
		const store = await loadStore();
		store.setActiveContext('chat');
		expect(store.activeContext).toBe('chat');
	});

	it('getActiveShortcuts includes global shortcuts always', async () => {
		const store = await loadStore();
		const active = store.getActiveShortcuts();
		const globalShortcuts = active.filter((s) => s.context === 'global');
		expect(globalShortcuts.length).toBeGreaterThan(0);
	});

	it('getActiveShortcuts includes chat shortcuts when context is chat', async () => {
		const store = await loadStore();
		store.setActiveContext('chat');
		const active = store.getActiveShortcuts();
		const chatShortcuts = active.filter((s) => s.context === 'chat');
		expect(chatShortcuts.length).toBeGreaterThan(0);
	});

	it('getActiveShortcuts excludes chat shortcuts when context is global', async () => {
		const store = await loadStore();
		store.setActiveContext('global');
		const active = store.getActiveShortcuts();
		const chatShortcuts = active.filter((s) => s.context === 'chat');
		expect(chatShortcuts.length).toBe(0);
	});

	it('getBinding returns default binding for known shortcut', async () => {
		const store = await loadStore();
		const binding = store.getBinding('new-conversation');
		expect(binding).toBeDefined();
		expect(binding!.key).toBe('n');
		expect(binding!.modifiers).toContain('primary');
	});

	it('getBinding returns undefined for unknown shortcut', async () => {
		const store = await loadStore();
		expect(store.getBinding('nonexistent')).toBeUndefined();
	});

	it('getShortcutsByContext returns only shortcuts for the given context', async () => {
		const store = await loadStore();
		const globalOnes = store.getShortcutsByContext('global');
		for (const s of globalOnes) {
			expect(s.context).toBe('global');
		}
		const chatOnes = store.getShortcutsByContext('chat');
		for (const s of chatOnes) {
			expect(s.context).toBe('chat');
		}
	});

	it('getPopulatedContexts returns contexts that have shortcuts', async () => {
		const store = await loadStore();
		const contexts = store.getPopulatedContexts();
		expect(contexts).toContain('global');
		expect(contexts).toContain('chat');
		expect(contexts).toContain('canvas');
	});

	it('registerAction and executeAction work together', async () => {
		const store = await loadStore();
		const handler = vi.fn();
		store.registerAction('test-action', handler);
		const result = store.executeAction('test-action');
		expect(result).toBe(true);
		expect(handler).toHaveBeenCalledOnce();
	});

	it('executeAction returns false for unregistered action', async () => {
		const store = await loadStore();
		expect(store.executeAction('unregistered')).toBe(false);
	});

	it('unregisterAction removes the handler', async () => {
		const store = await loadStore();
		const handler = vi.fn();
		store.registerAction('test-action', handler);
		store.unregisterAction('test-action');
		expect(store.executeAction('test-action')).toBe(false);
		expect(handler).not.toHaveBeenCalled();
	});

	it('clearOnLogout resets context and clears handlers', async () => {
		const store = await loadStore();
		const handler = vi.fn();
		store.setActiveContext('chat');
		store.registerAction('test-action', handler);
		store.clearOnLogout();
		expect(store.activeContext).toBe('global');
		expect(store.executeAction('test-action')).toBe(false);
	});

	it('all shortcuts have required fields', async () => {
		const store = await loadStore();
		for (const s of store.shortcuts) {
			expect(s.id).toBeTruthy();
			expect(s.label).toBeTruthy();
			expect(s.context).toBeTruthy();
			expect(s.defaultBinding).toBeDefined();
			expect(s.defaultBinding.key).toBeTruthy();
			expect(Array.isArray(s.defaultBinding.modifiers)).toBe(true);
			expect(typeof s.rebindable).toBe('boolean');
		}
	});

	it('no duplicate shortcut IDs exist', async () => {
		const store = await loadStore();
		const ids = store.shortcuts.map((s) => s.id);
		expect(new Set(ids).size).toBe(ids.length);
	});

	it('contextLabels has entries for all four contexts', async () => {
		const store = await loadStore();
		expect(store.contextLabels.global).toBe('Global');
		expect(store.contextLabels.chat).toBe('Chat');
		expect(store.contextLabels.sidebar).toBe('Sidebar');
		expect(store.contextLabels.canvas).toBe('Canvas');
	});

	describe('supplementary contexts', () => {
		it('getActiveShortcuts excludes canvas shortcuts by default', async () => {
			const store = await loadStore();
			store.setActiveContext('chat');
			const active = store.getActiveShortcuts();
			const canvasShortcuts = active.filter((s) => s.context === 'canvas');
			expect(canvasShortcuts.length).toBe(0);
		});

		it('addSupplementaryContext makes that context active alongside primary', async () => {
			const store = await loadStore();
			store.setActiveContext('chat');
			store.addSupplementaryContext('canvas');
			const active = store.getActiveShortcuts();
			const canvasShortcuts = active.filter((s) => s.context === 'canvas');
			expect(canvasShortcuts.length).toBeGreaterThan(0);
			const chatShortcuts = active.filter((s) => s.context === 'chat');
			expect(chatShortcuts.length).toBeGreaterThan(0);
		});

		it('removeSupplementaryContext stops including that context', async () => {
			const store = await loadStore();
			store.setActiveContext('chat');
			store.addSupplementaryContext('canvas');
			store.removeSupplementaryContext('canvas');
			const active = store.getActiveShortcuts();
			const canvasShortcuts = active.filter((s) => s.context === 'canvas');
			expect(canvasShortcuts.length).toBe(0);
		});

		it('multiple supplementary contexts can be active simultaneously', async () => {
			const store = await loadStore();
			store.setActiveContext('global');
			store.addSupplementaryContext('chat');
			store.addSupplementaryContext('canvas');
			const active = store.getActiveShortcuts();
			const chatShortcuts = active.filter((s) => s.context === 'chat');
			const canvasShortcuts = active.filter((s) => s.context === 'canvas');
			expect(chatShortcuts.length).toBeGreaterThan(0);
			expect(canvasShortcuts.length).toBeGreaterThan(0);
		});

		it('clearOnLogout clears supplementary contexts', async () => {
			const store = await loadStore();
			store.setActiveContext('chat');
			store.addSupplementaryContext('canvas');
			store.clearOnLogout();
			store.setActiveContext('chat');
			const active = store.getActiveShortcuts();
			const canvasShortcuts = active.filter((s) => s.context === 'canvas');
			expect(canvasShortcuts.length).toBe(0);
		});

		it('adding the same supplementary context twice is idempotent', async () => {
			const store = await loadStore();
			store.setActiveContext('chat');
			store.addSupplementaryContext('canvas');
			store.addSupplementaryContext('canvas');
			const active = store.getActiveShortcuts();
			const canvasShortcuts = active.filter((s) => s.context === 'canvas');
			expect(canvasShortcuts.length).toBe(6);
		});

		it('removing a non-existent supplementary context is a no-op', async () => {
			const store = await loadStore();
			store.removeSupplementaryContext('canvas');
			const active = store.getActiveShortcuts();
			expect(active.length).toBeGreaterThan(0);
		});
	});

	describe('canvas shortcuts', () => {
		it('has correct canvas shortcut definitions', async () => {
			const store = await loadStore();
			const canvasShortcuts = store.getShortcutsByContext('canvas');
			expect(canvasShortcuts.length).toBe(6);
			const ids = canvasShortcuts.map((s) => s.id);
			expect(ids).toContain('next-artifact');
			expect(ids).toContain('previous-artifact');
			expect(ids).toContain('copy-artifact');
			expect(ids).toContain('download-artifact');
			expect(ids).toContain('toggle-canvas-fullscreen');
			expect(ids).toContain('toggle-diff-view');
		});

		it('toggle-canvas is a global shortcut', async () => {
			const store = await loadStore();
			const binding = store.getBinding('toggle-canvas');
			expect(binding).toBeDefined();
			expect(binding!.key).toBe('a');
			expect(binding!.modifiers).toContain('primary');
			expect(binding!.modifiers).toContain('shift');
			const def = store.shortcuts.find((s) => s.id === 'toggle-canvas');
			expect(def!.context).toBe('global');
		});

		it('canvas shortcuts become active when canvas is supplementary context', async () => {
			const store = await loadStore();
			store.setActiveContext('chat');
			store.addSupplementaryContext('canvas');
			const active = store.getActiveShortcuts();
			expect(active.find((s) => s.id === 'next-artifact')).toBeDefined();
			expect(active.find((s) => s.id === 'previous-artifact')).toBeDefined();
			expect(active.find((s) => s.id === 'copy-artifact')).toBeDefined();
			expect(active.find((s) => s.id === 'download-artifact')).toBeDefined();
			expect(active.find((s) => s.id === 'toggle-canvas-fullscreen')).toBeDefined();
		});
	});
});
