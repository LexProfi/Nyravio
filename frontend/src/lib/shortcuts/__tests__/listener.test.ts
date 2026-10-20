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

import { describe, it, expect, afterEach, vi } from 'vitest';
import { resetPlatformCache } from '../platform';
import { isTextInputFocused, matchesKeyCombo, findMatchingShortcut } from '../listener';
import type { KeyCombo, ShortcutDefinition } from '../types';

function makeKeyEvent(overrides: Partial<KeyboardEvent> = {}): KeyboardEvent {
	return {
		key: '',
		metaKey: false,
		ctrlKey: false,
		shiftKey: false,
		altKey: false,
		...overrides
	} as unknown as KeyboardEvent;
}

function stubPlatform(mac: boolean) {
	vi.stubGlobal('navigator', {
		platform: mac ? 'MacIntel' : 'Win32',
		userAgent: ''
	});
	resetPlatformCache();
}

function mockActiveElement(el: Element | null) {
	vi.spyOn(document, 'activeElement', 'get').mockReturnValue(el);
}

describe('isTextInputFocused', () => {
	afterEach(() => {
		vi.restoreAllMocks();
		document.body.innerHTML = '';
	});

	it('returns true when a text input is focused', () => {
		const input = document.createElement('input');
		input.type = 'text';
		mockActiveElement(input);
		expect(isTextInputFocused()).toBe(true);
	});

	it('returns true when a textarea is focused', () => {
		const textarea = document.createElement('textarea');
		mockActiveElement(textarea);
		expect(isTextInputFocused()).toBe(true);
	});

	it('returns true when a search input is focused', () => {
		const input = document.createElement('input');
		input.type = 'search';
		mockActiveElement(input);
		expect(isTextInputFocused()).toBe(true);
	});

	it('returns true when a password input is focused', () => {
		const input = document.createElement('input');
		input.type = 'password';
		mockActiveElement(input);
		expect(isTextInputFocused()).toBe(true);
	});

	it('returns false when a checkbox input is focused', () => {
		const input = document.createElement('input');
		input.type = 'checkbox';
		mockActiveElement(input);
		expect(isTextInputFocused()).toBe(false);
	});

	it('returns false when a radio input is focused', () => {
		const input = document.createElement('input');
		input.type = 'radio';
		mockActiveElement(input);
		expect(isTextInputFocused()).toBe(false);
	});

	it('returns false when a button is focused', () => {
		const button = document.createElement('button');
		mockActiveElement(button);
		expect(isTextInputFocused()).toBe(false);
	});

	it('returns true when a contenteditable element is focused', () => {
		const div = document.createElement('div');
		div.contentEditable = 'true';
		document.body.appendChild(div);
		mockActiveElement(div);
		expect(isTextInputFocused()).toBe(true);
	});

	it('returns false when no element is focused', () => {
		mockActiveElement(null);
		expect(isTextInputFocused()).toBe(false);
	});
});

describe('matchesKeyCombo', () => {
	afterEach(() => {
		vi.unstubAllGlobals();
		resetPlatformCache();
	});

	it('matches Cmd+N on Mac', () => {
		stubPlatform(true);
		const combo: KeyCombo = { key: 'n', modifiers: ['primary'] };
		const event = makeKeyEvent({ key: 'n', metaKey: true });
		expect(matchesKeyCombo(event, combo)).toBe(true);
	});

	it('matches Ctrl+N on PC', () => {
		stubPlatform(false);
		const combo: KeyCombo = { key: 'n', modifiers: ['primary'] };
		const event = makeKeyEvent({ key: 'n', ctrlKey: true });
		expect(matchesKeyCombo(event, combo)).toBe(true);
	});

	it('does not match Ctrl+N on Mac', () => {
		stubPlatform(true);
		const combo: KeyCombo = { key: 'n', modifiers: ['primary'] };
		const event = makeKeyEvent({ key: 'n', ctrlKey: true });
		expect(matchesKeyCombo(event, combo)).toBe(false);
	});

	it('does not match Meta+N on PC', () => {
		stubPlatform(false);
		const combo: KeyCombo = { key: 'n', modifiers: ['primary'] };
		const event = makeKeyEvent({ key: 'n', metaKey: true });
		expect(matchesKeyCombo(event, combo)).toBe(false);
	});

	it('requires exact modifier match — rejects extra shift', () => {
		stubPlatform(false);
		const combo: KeyCombo = { key: 'n', modifiers: ['primary'] };
		const event = makeKeyEvent({ key: 'n', ctrlKey: true, shiftKey: true });
		expect(matchesKeyCombo(event, combo)).toBe(false);
	});

	it('matches multi-modifier combo Cmd+Shift+S on Mac', () => {
		stubPlatform(true);
		const combo: KeyCombo = { key: 's', modifiers: ['primary', 'shift'] };
		const event = makeKeyEvent({ key: 'S', metaKey: true, shiftKey: true });
		expect(matchesKeyCombo(event, combo)).toBe(true);
	});

	it('matches multi-modifier combo Ctrl+Shift+S on PC', () => {
		stubPlatform(false);
		const combo: KeyCombo = { key: 's', modifiers: ['primary', 'shift'] };
		const event = makeKeyEvent({ key: 'S', ctrlKey: true, shiftKey: true });
		expect(matchesKeyCombo(event, combo)).toBe(true);
	});

	it('is case-insensitive on key matching', () => {
		stubPlatform(false);
		const combo: KeyCombo = { key: 'n', modifiers: ['primary'] };
		const event = makeKeyEvent({ key: 'N', ctrlKey: true });
		expect(matchesKeyCombo(event, combo)).toBe(true);
	});

	it('rejects wrong key', () => {
		stubPlatform(false);
		const combo: KeyCombo = { key: 'n', modifiers: ['primary'] };
		const event = makeKeyEvent({ key: 'm', ctrlKey: true });
		expect(matchesKeyCombo(event, combo)).toBe(false);
	});

	it('matches alt modifier', () => {
		stubPlatform(false);
		const combo: KeyCombo = { key: 'x', modifiers: ['alt'] };
		const event = makeKeyEvent({ key: 'x', altKey: true });
		expect(matchesKeyCombo(event, combo)).toBe(true);
	});

	it('rejects unexpected ctrl on Mac when primary not required', () => {
		stubPlatform(true);
		const combo: KeyCombo = { key: 'x', modifiers: ['shift'] };
		const event = makeKeyEvent({ key: 'x', shiftKey: true, ctrlKey: true });
		expect(matchesKeyCombo(event, combo)).toBe(false);
	});

	it('rejects extra ctrl on Mac even when primary (meta) is required', () => {
		stubPlatform(true);
		const combo: KeyCombo = { key: 'n', modifiers: ['primary'] };
		const event = makeKeyEvent({ key: 'n', metaKey: true, ctrlKey: true });
		expect(matchesKeyCombo(event, combo)).toBe(false);
	});

	it('matches combo with no modifiers', () => {
		stubPlatform(false);
		const combo: KeyCombo = { key: 'escape', modifiers: [] };
		const event = makeKeyEvent({ key: 'Escape' });
		expect(matchesKeyCombo(event, combo)).toBe(true);
	});
});

describe('findMatchingShortcut', () => {
	const testShortcuts: ShortcutDefinition[] = [
		{
			id: 'test-global',
			label: 'Test Global',
			context: 'global',
			defaultBinding: { key: 'n', modifiers: ['primary'] },
			rebindable: true
		},
		{
			id: 'test-chat',
			label: 'Test Chat',
			context: 'chat',
			defaultBinding: { key: 's', modifiers: ['primary', 'shift'] },
			rebindable: true
		},
		{
			id: 'test-unmod',
			label: 'Test Unmodified',
			context: 'global',
			defaultBinding: { key: '?', modifiers: [] },
			rebindable: true
		}
	];

	const getBinding = (id: string) => testShortcuts.find((s) => s.id === id)?.defaultBinding;

	afterEach(() => {
		vi.restoreAllMocks();
		vi.unstubAllGlobals();
		resetPlatformCache();
	});

	it('returns matching shortcut for key event', () => {
		stubPlatform(false);
		const event = makeKeyEvent({ key: 'n', ctrlKey: true });
		const result = findMatchingShortcut(event, testShortcuts, getBinding);
		expect(result?.id).toBe('test-global');
	});

	it('returns null when no shortcut matches', () => {
		stubPlatform(false);
		const event = makeKeyEvent({ key: 'x', ctrlKey: true });
		const result = findMatchingShortcut(event, testShortcuts, getBinding);
		expect(result).toBeNull();
	});

	it('suppresses unmodified shortcuts when text input is focused', () => {
		stubPlatform(false);
		const input = document.createElement('input');
		input.type = 'text';
		vi.spyOn(document, 'activeElement', 'get').mockReturnValue(input);
		const event = makeKeyEvent({ key: '?' });
		const result = findMatchingShortcut(event, testShortcuts, getBinding);
		expect(result).toBeNull();
	});

	it('does not suppress modified shortcuts when text input is focused', () => {
		stubPlatform(false);
		const input = document.createElement('input');
		input.type = 'text';
		vi.spyOn(document, 'activeElement', 'get').mockReturnValue(input);
		const event = makeKeyEvent({ key: 'n', ctrlKey: true });
		const result = findMatchingShortcut(event, testShortcuts, getBinding);
		expect(result?.id).toBe('test-global');
	});

	it('returns first matching shortcut when multiple could match', () => {
		stubPlatform(false);
		const duplicates: ShortcutDefinition[] = [
			{
				id: 'first',
				label: 'First',
				context: 'global',
				defaultBinding: { key: 'a', modifiers: ['primary'] },
				rebindable: true
			},
			{
				id: 'second',
				label: 'Second',
				context: 'global',
				defaultBinding: { key: 'a', modifiers: ['primary'] },
				rebindable: true
			}
		];
		const getBind = (id: string) => duplicates.find((s) => s.id === id)?.defaultBinding;
		const event = makeKeyEvent({ key: 'a', ctrlKey: true });
		const result = findMatchingShortcut(event, duplicates, getBind);
		expect(result?.id).toBe('first');
	});
});
