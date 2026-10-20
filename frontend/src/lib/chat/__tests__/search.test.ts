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

import { describe, it, expect, beforeEach } from 'vitest';
import { chatSearchStore } from '../search.svelte';
import type { ChatMessage } from '../types';

function makeMessage(id: string, content: string): ChatMessage {
	return {
		id,
		threadId: 'thread-1',
		role: 'user',
		content,
		createdAt: new Date().toISOString()
	};
}

describe('chatSearchStore', () => {
	beforeEach(() => {
		chatSearchStore.close();
	});

	describe('open/close', () => {
		it('starts closed', () => {
			expect(chatSearchStore.isOpen).toBe(false);
		});

		it('opens', () => {
			chatSearchStore.open();
			expect(chatSearchStore.isOpen).toBe(true);
		});

		it('closes and resets state', () => {
			chatSearchStore.open();
			chatSearchStore.setQuery('test', [makeMessage('1', 'test message')]);
			chatSearchStore.close();
			expect(chatSearchStore.isOpen).toBe(false);
			expect(chatSearchStore.query).toBe('');
			expect(chatSearchStore.currentIndex).toBe(-1);
			expect(chatSearchStore.totalMatches).toBe(0);
		});
	});

	describe('setQuery', () => {
		it('sets query and computes matches', () => {
			chatSearchStore.open();
			chatSearchStore.setQuery('hello', [makeMessage('1', 'hello world hello')]);
			expect(chatSearchStore.query).toBe('hello');
			expect(chatSearchStore.totalMatches).toBe(2);
			expect(chatSearchStore.currentIndex).toBe(0);
		});

		it('returns 0 matches for query shorter than 2 chars', () => {
			chatSearchStore.setQuery('h', [makeMessage('1', 'hello')]);
			expect(chatSearchStore.totalMatches).toBe(0);
			expect(chatSearchStore.currentIndex).toBe(-1);
		});

		it('returns 0 matches when no messages', () => {
			chatSearchStore.setQuery('hello', []);
			expect(chatSearchStore.totalMatches).toBe(0);
		});

		it('returns 0 matches when query not found', () => {
			chatSearchStore.setQuery('xyz', [makeMessage('1', 'hello world')]);
			expect(chatSearchStore.totalMatches).toBe(0);
			expect(chatSearchStore.currentIndex).toBe(-1);
		});

		it('computes matches across multiple messages', () => {
			const messages = [
				makeMessage('1', 'hello first'),
				makeMessage('2', 'second message'),
				makeMessage('3', 'hello third hello')
			];
			chatSearchStore.setQuery('hello', messages);
			expect(chatSearchStore.totalMatches).toBe(3);
		});

		it('computes correct match offsets', () => {
			const messages = [
				makeMessage('1', 'hello first hello'),
				makeMessage('2', 'no match here'),
				makeMessage('3', 'hello third')
			];
			chatSearchStore.setQuery('hello', messages);
			expect(chatSearchStore.getMessageMatchStart(0)).toBe(0);
			expect(chatSearchStore.getMessageMatchStart(1)).toBe(2);
			expect(chatSearchStore.getMessageMatchStart(2)).toBe(2);
		});

		it('resets currentIndex when matches go to 0', () => {
			chatSearchStore.setQuery('hello', [makeMessage('1', 'hello')]);
			expect(chatSearchStore.currentIndex).toBe(0);
			chatSearchStore.setQuery('xyz', [makeMessage('1', 'hello')]);
			expect(chatSearchStore.currentIndex).toBe(-1);
		});

		it('clamps currentIndex when matches decrease', () => {
			const msgs = [makeMessage('1', 'ab ab ab')];
			chatSearchStore.setQuery('ab', msgs);
			chatSearchStore.next();
			chatSearchStore.next();
			expect(chatSearchStore.currentIndex).toBe(2);
			chatSearchStore.setQuery('ab ab', msgs);
			expect(chatSearchStore.currentIndex).toBe(0);
		});
	});

	describe('navigation', () => {
		it('next wraps around', () => {
			chatSearchStore.setQuery('ab', [makeMessage('1', 'ab ab ab')]);
			expect(chatSearchStore.currentIndex).toBe(0);
			chatSearchStore.next();
			expect(chatSearchStore.currentIndex).toBe(1);
			chatSearchStore.next();
			expect(chatSearchStore.currentIndex).toBe(2);
			chatSearchStore.next();
			expect(chatSearchStore.currentIndex).toBe(0);
		});

		it('prev wraps around', () => {
			chatSearchStore.setQuery('ab', [makeMessage('1', 'ab ab ab')]);
			expect(chatSearchStore.currentIndex).toBe(0);
			chatSearchStore.prev();
			expect(chatSearchStore.currentIndex).toBe(2);
			chatSearchStore.prev();
			expect(chatSearchStore.currentIndex).toBe(1);
		});

		it('next does nothing with 0 matches', () => {
			chatSearchStore.setQuery('xyz', [makeMessage('1', 'hello')]);
			chatSearchStore.next();
			expect(chatSearchStore.currentIndex).toBe(-1);
		});

		it('prev does nothing with 0 matches', () => {
			chatSearchStore.setQuery('xyz', [makeMessage('1', 'hello')]);
			chatSearchStore.prev();
			expect(chatSearchStore.currentIndex).toBe(-1);
		});
	});

	describe('getMessageMatchStart', () => {
		it('returns 0 for out-of-range index', () => {
			expect(chatSearchStore.getMessageMatchStart(-1)).toBe(0);
			expect(chatSearchStore.getMessageMatchStart(100)).toBe(0);
		});
	});

	describe('clearOnLogout', () => {
		it('resets all state', () => {
			chatSearchStore.open();
			chatSearchStore.setQuery('hello', [makeMessage('1', 'hello')]);
			chatSearchStore.clearOnLogout();
			expect(chatSearchStore.isOpen).toBe(false);
			expect(chatSearchStore.query).toBe('');
			expect(chatSearchStore.currentIndex).toBe(-1);
			expect(chatSearchStore.totalMatches).toBe(0);
			expect(chatSearchStore.matchOffsets).toEqual([]);
		});
	});

	describe('code block matches', () => {
		it('counts matches in code blocks', () => {
			const msg = makeMessage('1', 'text before\n```js\nhello world\n```\ntext after');
			chatSearchStore.setQuery('hello', [msg]);
			expect(chatSearchStore.totalMatches).toBe(1);
		});

		it('counts matches in both text and code blocks', () => {
			const msg = makeMessage('1', 'hello text\n```\nhello code\n```');
			chatSearchStore.setQuery('hello', [msg]);
			expect(chatSearchStore.totalMatches).toBe(2);
		});

		it('computes correct offsets across text and code blocks', () => {
			const messages = [
				makeMessage('1', 'hello before\n```\nhello code hello\n```\nhello after'),
				makeMessage('2', 'hello second')
			];
			chatSearchStore.setQuery('hello', messages);
			expect(chatSearchStore.getMessageMatchStart(0)).toBe(0);
			expect(chatSearchStore.getMessageMatchStart(1)).toBe(4);
			expect(chatSearchStore.totalMatches).toBe(5);
		});
	});
});
