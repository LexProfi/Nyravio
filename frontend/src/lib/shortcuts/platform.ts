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

import type { KeyCombo, ModifierKey } from './types.ts';

const MAC_PATTERN = /Mac|iPhone|iPad|iPod/i;

const MAC_MODIFIER_SYMBOLS: Record<ModifierKey, string> = {
	primary: '\u2318',
	shift: '\u21E7',
	alt: '\u2325'
};

const PC_MODIFIER_LABELS: Record<ModifierKey, string> = {
	primary: 'Ctrl',
	shift: 'Shift',
	alt: 'Alt'
};

const KEY_DISPLAY_NAMES: Record<string, string> = {
	',': ',',
	'.': '.',
	'/': '/',
	'[': '[',
	']': ']',
	';': ';',
	"'": "'",
	'\\': '\\',
	'-': '-',
	'=': '=',
	'`': '`',
	escape: 'Esc',
	enter: '\u21B5',
	arrowup: '\u2191',
	arrowdown: '\u2193',
	arrowleft: '\u2190',
	arrowright: '\u2192',
	backspace: '\u232B',
	delete: '\u2326',
	tab: 'Tab',
	' ': 'Space',
	home: 'Home',
	end: 'End'
};

let cachedIsMac: boolean | null = null;

export function detectMacPlatform(): boolean {
	if (typeof navigator === 'undefined') return false;
	const platform = navigator.platform ?? '';
	const userAgent = navigator.userAgent ?? '';
	return MAC_PATTERN.test(platform) || MAC_PATTERN.test(userAgent);
}

export function isMac(): boolean {
	if (cachedIsMac === null) {
		cachedIsMac = detectMacPlatform();
	}
	return cachedIsMac;
}

export function resetPlatformCache(): void {
	cachedIsMac = null;
}

export function getModifierSymbol(modifier: ModifierKey): string {
	return isMac() ? MAC_MODIFIER_SYMBOLS[modifier] : PC_MODIFIER_LABELS[modifier];
}

export function formatKeyName(key: string): string {
	const lower = key.toLowerCase();
	if (KEY_DISPLAY_NAMES[lower] !== undefined) {
		return KEY_DISPLAY_NAMES[lower];
	}
	return key.toUpperCase();
}

export function formatKeyCombo(combo: KeyCombo): string {
	const mac = isMac();
	const modifierMap = mac ? MAC_MODIFIER_SYMBOLS : PC_MODIFIER_LABELS;
	const parts = combo.modifiers.map((m) => modifierMap[m]);
	parts.push(formatKeyName(combo.key));
	return mac ? parts.join('') : parts.join('+');
}
