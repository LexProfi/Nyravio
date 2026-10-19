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

beforeEach(() => {
	vi.resetModules();
});

describe('messageRatingsStore', () => {
	it('returns null for unrated message', async () => {
		const { messageRatingsStore } = await import('../messageRatings.svelte');
		expect(messageRatingsStore.get('msg-1')).toBeNull();
	});

	it('sets and gets a good rating', async () => {
		const { messageRatingsStore } = await import('../messageRatings.svelte');
		messageRatingsStore.set('msg-1', 'good');
		expect(messageRatingsStore.get('msg-1')).toBe('good');
	});

	it('sets and gets a bad rating', async () => {
		const { messageRatingsStore } = await import('../messageRatings.svelte');
		messageRatingsStore.set('msg-1', 'bad');
		expect(messageRatingsStore.get('msg-1')).toBe('bad');
	});

	it('toggles off when same rating is set again', async () => {
		const { messageRatingsStore } = await import('../messageRatings.svelte');
		messageRatingsStore.set('msg-1', 'good');
		messageRatingsStore.set('msg-1', 'good');
		expect(messageRatingsStore.get('msg-1')).toBeNull();
	});

	it('switches rating from good to bad', async () => {
		const { messageRatingsStore } = await import('../messageRatings.svelte');
		messageRatingsStore.set('msg-1', 'good');
		messageRatingsStore.set('msg-1', 'bad');
		expect(messageRatingsStore.get('msg-1')).toBe('bad');
	});

	it('stores ratings for multiple messages independently', async () => {
		const { messageRatingsStore } = await import('../messageRatings.svelte');
		messageRatingsStore.set('msg-1', 'good');
		messageRatingsStore.set('msg-2', 'bad');
		expect(messageRatingsStore.get('msg-1')).toBe('good');
		expect(messageRatingsStore.get('msg-2')).toBe('bad');
	});

	it('clearAll removes all ratings', async () => {
		const { messageRatingsStore } = await import('../messageRatings.svelte');
		messageRatingsStore.set('msg-1', 'good');
		messageRatingsStore.set('msg-2', 'bad');
		messageRatingsStore.clearAll();
		expect(messageRatingsStore.get('msg-1')).toBeNull();
		expect(messageRatingsStore.get('msg-2')).toBeNull();
	});
});
