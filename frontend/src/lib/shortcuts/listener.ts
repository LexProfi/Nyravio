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

import type { KeyCombo, ShortcutDefinition } from './types.ts';
import { isMac } from './platform.ts';

const TEXT_INPUT_TAGS: ReadonlySet<string> = new Set(['INPUT', 'TEXTAREA', 'SELECT']);

const TYPEABLE_INPUT_TYPES: ReadonlySet<string> = new Set([
	'text',
	'search',
	'url',
	'tel',
	'email',
	'password',
	'number'
]);

export function isTextInputFocused(): boolean {
	const el = document.activeElement;
	if (!el) return false;

	if (TEXT_INPUT_TAGS.has(el.tagName)) {
		if (el.tagName === 'INPUT') {
			const type = (el as HTMLInputElement).type?.toLowerCase() ?? 'text';
			return TYPEABLE_INPUT_TYPES.has(type);
		}
		return true;
	}

	const htmlEl = el as HTMLElement;
	if (htmlEl.isContentEditable || htmlEl.contentEditable === 'true') return true;

	return false;
}

export function matchesKeyCombo(event: KeyboardEvent, combo: KeyCombo): boolean {
	const mac = isMac();

	const primaryPressed = mac ? event.metaKey : event.ctrlKey;
	const wantPrimary = combo.modifiers.includes('primary');
	if (primaryPressed !== wantPrimary) return false;

	const wantShift = combo.modifiers.includes('shift');
	if (event.shiftKey !== wantShift) return false;

	const wantAlt = combo.modifiers.includes('alt');
	if (event.altKey !== wantAlt) return false;

	if (mac && !wantPrimary && event.ctrlKey) return false;
	if (!mac && event.metaKey) return false;

	return event.key.toLowerCase() === combo.key.toLowerCase();
}

export function findMatchingShortcut(
	event: KeyboardEvent,
	shortcuts: readonly ShortcutDefinition[],
	getBinding: (id: string) => KeyCombo | undefined
): ShortcutDefinition | null {
	const inTextInput = isTextInputFocused();

	for (const shortcut of shortcuts) {
		const binding = getBinding(shortcut.id);
		if (!binding) continue;

		if (inTextInput && binding.modifiers.length === 0) continue;

		if (matchesKeyCombo(event, binding)) return shortcut;
	}

	return null;
}
