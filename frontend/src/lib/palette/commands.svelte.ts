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

import { SvelteMap } from 'svelte/reactivity';
import type { PaletteCommand, CommandCategory } from './types.ts';
import { registerSessionStore } from '#lib/session/registry.ts';

const CATEGORY_ORDER: readonly CommandCategory[] = [
	'general',
	'navigation',
	'appearance',
	'model',
	'chat'
];

const CATEGORY_LABELS: Record<CommandCategory, string> = {
	general: 'General',
	navigation: 'Navigation',
	appearance: 'Appearance',
	model: 'Model',
	chat: 'Chat'
};

const registeredCommands = new SvelteMap<string, PaletteCommand>();

function register(command: PaletteCommand): void {
	registeredCommands.set(command.id, command);
}

function registerMany(commands: readonly PaletteCommand[]): void {
	for (const cmd of commands) {
		registeredCommands.set(cmd.id, cmd);
	}
}

function unregister(id: string): void {
	registeredCommands.delete(id);
}

function unregisterMany(ids: readonly string[]): void {
	for (const id of ids) {
		registeredCommands.delete(id);
	}
}

function getAll(): PaletteCommand[] {
	return Array.from(registeredCommands.values());
}

function getGrouped(): Array<{
	category: CommandCategory;
	label: string;
	commands: PaletteCommand[];
}> {
	const all = getAll();
	const groups: Array<{ category: CommandCategory; label: string; commands: PaletteCommand[] }> =
		[];

	for (const cat of CATEGORY_ORDER) {
		const cmds = all.filter((c) => c.category === cat);
		if (cmds.length > 0) {
			groups.push({ category: cat, label: CATEGORY_LABELS[cat], commands: cmds });
		}
	}

	return groups;
}

function execute(id: string): boolean {
	const cmd = registeredCommands.get(id);
	if (!cmd) return false;
	cmd.execute();
	return true;
}

function clearOnLogout(): void {
	registeredCommands.clear();
}

registerSessionStore(clearOnLogout);

export const commandStore = {
	get commands(): readonly PaletteCommand[] {
		return getAll();
	},
	get grouped() {
		return getGrouped();
	},
	get categoryLabels(): Record<CommandCategory, string> {
		return CATEGORY_LABELS;
	},
	register,
	registerMany,
	unregister,
	unregisterMany,
	execute,
	getAll,
	getGrouped,
	clearOnLogout
};
