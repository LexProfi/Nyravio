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

import { describe, it, expect, beforeEach, afterEach, vi } from 'vitest';
import {
	detectMacPlatform,
	isMac,
	resetPlatformCache,
	getModifierSymbol,
	formatKeyName,
	formatKeyCombo
} from '../platform';

describe('platform detection', () => {
	beforeEach(() => {
		resetPlatformCache();
	});

	afterEach(() => {
		vi.unstubAllGlobals();
		resetPlatformCache();
	});

	it('detects Mac platform from navigator.platform', () => {
		vi.stubGlobal('navigator', { platform: 'MacIntel', userAgent: '' });
		expect(detectMacPlatform()).toBe(true);
	});

	it('detects Mac platform from navigator.userAgent', () => {
		vi.stubGlobal('navigator', {
			platform: '',
			userAgent: 'Mozilla/5.0 (Macintosh; Intel Mac OS X)'
		});
		expect(detectMacPlatform()).toBe(true);
	});

	it('detects iPad as Mac platform', () => {
		vi.stubGlobal('navigator', { platform: 'iPad', userAgent: '' });
		expect(detectMacPlatform()).toBe(true);
	});

	it('detects non-Mac platform', () => {
		vi.stubGlobal('navigator', { platform: 'Win32', userAgent: 'Mozilla/5.0 (Windows NT 10.0)' });
		expect(detectMacPlatform()).toBe(false);
	});

	it('defaults to non-Mac when navigator is undefined', () => {
		const original = globalThis.navigator;
		Object.defineProperty(globalThis, 'navigator', { value: undefined, configurable: true });
		expect(detectMacPlatform()).toBe(false);
		Object.defineProperty(globalThis, 'navigator', { value: original, configurable: true });
	});

	it('caches platform detection result', () => {
		vi.stubGlobal('navigator', { platform: 'MacIntel', userAgent: '' });
		expect(isMac()).toBe(true);
		vi.stubGlobal('navigator', { platform: 'Win32', userAgent: '' });
		expect(isMac()).toBe(true);
	});

	it('resetPlatformCache clears cached value', () => {
		vi.stubGlobal('navigator', { platform: 'MacIntel', userAgent: '' });
		expect(isMac()).toBe(true);
		resetPlatformCache();
		vi.stubGlobal('navigator', { platform: 'Win32', userAgent: '' });
		expect(isMac()).toBe(false);
	});
});

describe('getModifierSymbol', () => {
	afterEach(() => {
		vi.unstubAllGlobals();
		resetPlatformCache();
	});

	it('returns Mac symbols on Mac platform', () => {
		vi.stubGlobal('navigator', { platform: 'MacIntel', userAgent: '' });
		resetPlatformCache();
		expect(getModifierSymbol('primary')).toBe('\u2318');
		expect(getModifierSymbol('shift')).toBe('\u21E7');
		expect(getModifierSymbol('alt')).toBe('\u2325');
	});

	it('returns PC labels on non-Mac platform', () => {
		vi.stubGlobal('navigator', { platform: 'Win32', userAgent: '' });
		resetPlatformCache();
		expect(getModifierSymbol('primary')).toBe('Ctrl');
		expect(getModifierSymbol('shift')).toBe('Shift');
		expect(getModifierSymbol('alt')).toBe('Alt');
	});
});

describe('formatKeyName', () => {
	it('uppercases single letter keys', () => {
		expect(formatKeyName('n')).toBe('N');
		expect(formatKeyName('b')).toBe('B');
	});

	it('returns special key symbols', () => {
		expect(formatKeyName('escape')).toBe('Esc');
		expect(formatKeyName('enter')).toBe('\u21B5');
		expect(formatKeyName('backspace')).toBe('\u232B');
		expect(formatKeyName('arrowup')).toBe('\u2191');
		expect(formatKeyName('arrowdown')).toBe('\u2193');
	});

	it('preserves punctuation keys', () => {
		expect(formatKeyName(',')).toBe(',');
		expect(formatKeyName('/')).toBe('/');
		expect(formatKeyName('[')).toBe('[');
	});
});

describe('formatKeyCombo', () => {
	afterEach(() => {
		vi.unstubAllGlobals();
		resetPlatformCache();
	});

	it('formats Mac combo with symbols and no separator', () => {
		vi.stubGlobal('navigator', { platform: 'MacIntel', userAgent: '' });
		resetPlatformCache();
		expect(formatKeyCombo({ key: 'n', modifiers: ['primary'] })).toBe('\u2318N');
	});

	it('formats PC combo with labels and plus separator', () => {
		vi.stubGlobal('navigator', { platform: 'Win32', userAgent: '' });
		resetPlatformCache();
		expect(formatKeyCombo({ key: 'n', modifiers: ['primary'] })).toBe('Ctrl+N');
	});

	it('formats multi-modifier Mac combo', () => {
		vi.stubGlobal('navigator', { platform: 'MacIntel', userAgent: '' });
		resetPlatformCache();
		expect(formatKeyCombo({ key: 's', modifiers: ['primary', 'shift'] })).toBe('\u2318\u21E7S');
	});

	it('formats multi-modifier PC combo', () => {
		vi.stubGlobal('navigator', { platform: 'Win32', userAgent: '' });
		resetPlatformCache();
		expect(formatKeyCombo({ key: 's', modifiers: ['primary', 'shift'] })).toBe('Ctrl+Shift+S');
	});

	it('formats combo with special key', () => {
		vi.stubGlobal('navigator', { platform: 'Win32', userAgent: '' });
		resetPlatformCache();
		expect(formatKeyCombo({ key: ',', modifiers: ['primary'] })).toBe('Ctrl+,');
	});

	it('formats standalone key without modifiers', () => {
		vi.stubGlobal('navigator', { platform: 'Win32', userAgent: '' });
		resetPlatformCache();
		expect(formatKeyCombo({ key: 'escape', modifiers: [] })).toBe('Esc');
	});
});
