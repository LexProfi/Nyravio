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
import { commandStore } from '../commands.svelte';
import type { PaletteCommand } from '../types';

function makeCommand(overrides: Partial<PaletteCommand> = {}): PaletteCommand {
	return {
		id: 'test-cmd',
		label: 'Test Command',
		category: 'general',
		execute: vi.fn(),
		...overrides
	};
}

describe('commandStore', () => {
	beforeEach(() => {
		commandStore.clearOnLogout();
	});

	it('starts with no commands', () => {
		expect(commandStore.commands).toEqual([]);
	});

	it('registers a single command', () => {
		const cmd = makeCommand({ id: 'cmd-a', label: 'Alpha' });
		commandStore.register(cmd);
		expect(commandStore.commands).toHaveLength(1);
		expect(commandStore.commands[0].id).toBe('cmd-a');
	});

	it('registers multiple commands at once', () => {
		commandStore.registerMany([
			makeCommand({ id: 'cmd-a', label: 'Alpha' }),
			makeCommand({ id: 'cmd-b', label: 'Beta' })
		]);
		expect(commandStore.commands).toHaveLength(2);
	});

	it('unregisters a command by id', () => {
		commandStore.register(makeCommand({ id: 'cmd-a', label: 'Alpha' }));
		commandStore.unregister('cmd-a');
		expect(commandStore.commands).toHaveLength(0);
	});

	it('unregisters multiple commands at once', () => {
		commandStore.registerMany([
			makeCommand({ id: 'cmd-a' }),
			makeCommand({ id: 'cmd-b' }),
			makeCommand({ id: 'cmd-c' })
		]);
		commandStore.unregisterMany(['cmd-a', 'cmd-c']);
		expect(commandStore.commands).toHaveLength(1);
		expect(commandStore.commands[0].id).toBe('cmd-b');
	});

	it('overwrites command with same id on re-register', () => {
		commandStore.register(makeCommand({ id: 'cmd-a', label: 'Old' }));
		commandStore.register(makeCommand({ id: 'cmd-a', label: 'New' }));
		expect(commandStore.commands).toHaveLength(1);
		expect(commandStore.commands[0].label).toBe('New');
	});

	it('executes a command by id', () => {
		const handler = vi.fn();
		commandStore.register(makeCommand({ id: 'cmd-a', execute: handler }));
		const result = commandStore.execute('cmd-a');
		expect(result).toBe(true);
		expect(handler).toHaveBeenCalledOnce();
	});

	it('returns false when executing non-existent command', () => {
		const result = commandStore.execute('non-existent');
		expect(result).toBe(false);
	});

	it('groups commands by category in defined order', () => {
		commandStore.registerMany([
			makeCommand({ id: 'cmd-model', label: 'Model', category: 'model' }),
			makeCommand({ id: 'cmd-general', label: 'General', category: 'general' }),
			makeCommand({ id: 'cmd-nav', label: 'Nav', category: 'navigation' }),
			makeCommand({ id: 'cmd-appear', label: 'Appear', category: 'appearance' })
		]);
		const groups = commandStore.grouped;
		expect(groups).toHaveLength(4);
		expect(groups[0].category).toBe('general');
		expect(groups[1].category).toBe('navigation');
		expect(groups[2].category).toBe('appearance');
		expect(groups[3].category).toBe('model');
	});

	it('omits empty categories from groups', () => {
		commandStore.register(makeCommand({ id: 'cmd-a', category: 'general' }));
		const groups = commandStore.grouped;
		expect(groups).toHaveLength(1);
		expect(groups[0].category).toBe('general');
	});

	it('provides category labels', () => {
		expect(commandStore.categoryLabels.general).toBe('General');
		expect(commandStore.categoryLabels.navigation).toBe('Navigation');
		expect(commandStore.categoryLabels.appearance).toBe('Appearance');
		expect(commandStore.categoryLabels.model).toBe('Model');
		expect(commandStore.categoryLabels.chat).toBe('Chat');
	});

	it('clears all commands on logout', () => {
		commandStore.registerMany([makeCommand({ id: 'cmd-a' }), makeCommand({ id: 'cmd-b' })]);
		commandStore.clearOnLogout();
		expect(commandStore.commands).toEqual([]);
	});

	it('unregister on non-existent id does not throw', () => {
		expect(() => commandStore.unregister('non-existent')).not.toThrow();
	});
});
