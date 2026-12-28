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

import { getContext, onDestroy, setContext, tick } from 'svelte';
type Draft = { dirty: () => boolean; save: () => Promise<void>; busy: () => boolean };
type Decision = 'save' | 'discard' | 'cancel';
const scope = Symbol('admin-drafts');
export function draftScope(ask: () => Promise<Decision>) {
	const drafts = new Set<Draft>();
	const pending = () => [...drafts].filter((d) => d.dirty());
	let deciding = false;
	async function leave(only?: Draft) {
		const items = only ? (only.dirty() ? [only] : []) : pending();
		if (deciding || items.some((d) => d.busy())) return false;
		if (!items.length) return true;
		deciding = true;
		try {
			const choice = await ask();
			if (choice === 'save') {
				for (const item of items) {
					if (!drafts.has(item) || item.busy()) return false;
					if (!item.dirty()) continue;
					await item.save();
					await tick();
					if (item.dirty()) return false;
				}
				return only ? !only.dirty() : pending().length === 0;
			}
			return choice === 'discard';
		} finally {
			deciding = false;
		}
	}
	setContext(scope, { drafts, leave });
	return { dirty: () => deciding || pending().length > 0, leave };
}
export function registerDraft(
	dirty: () => boolean,
	save: () => Promise<void>,
	busy: () => boolean
) {
	const context = getContext<
		{ drafts: Set<Draft>; leave: (item: Draft) => Promise<boolean> } | undefined
	>(scope);
	const item = { dirty, save, busy };
	context?.drafts.add(item);
	onDestroy(() => context?.drafts.delete(item));
	return async (close: () => void) => {
		if (!busy() && (!dirty() || !context || (await context.leave(item)))) close();
	};
}
