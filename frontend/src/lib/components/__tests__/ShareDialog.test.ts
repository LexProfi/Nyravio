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

// @vitest-environment jsdom
import { it, expect, vi } from 'vitest';
import { render, screen, fireEvent } from '@testing-library/svelte';
import { writable, fromStore } from 'svelte/store';
import { tick } from 'svelte';
import ShareDialog from '../ShareDialog.svelte';
import type { ThreadSummary } from '#lib/chat/types.ts';
const credentials = writable(0);
const token = fromStore(credentials);
vi.mock('#lib/api/client.ts', () => ({
	api: {
		get: vi.fn(async () => {
			void token.current;
			return {
				status: 'active',
				publicationId: 'publication',
				shareId: 'example',
				serverTime: new Date().toISOString(),
				expiresAt: new Date(Date.now() + 60000).toISOString(),
				policy: { defaultHours: 168, revision: 0 }
			};
		})
	}
}));
vi.mock('#lib/chat/store.svelte.ts', () => ({
	chatStore: {
		reviewSharing: vi.fn(async () => ({
			title: 'Proposed',
			previousTitle: 'Existing',
			changes: ['user', 'assistant'].map((role) => ({
				status: 'Added',
				after: { role, content: 'Message', reactions: [] }
			})),
			confirmation: 'test'
		}))
	}
}));
it('keeps the reviewed proposal on a same-thread refresh and clears it when switching conversations', async () => {
	const props = { thread: { id: 'first' } as ThreadSummary, open: true, onclose: vi.fn() };
	const view = render(ShareDialog, props);
	await fireEvent.click(await screen.findByText('Update snapshot'));
	await screen.findByText('Confirm update');
	expect(screen.getByText('Added · User')).toBeTruthy();
	expect(screen.getByText('Added · Assistant')).toBeTruthy();
	await view.rerender({ ...props, thread: { ...props.thread, title: 'Refreshed' } });
	expect(screen.getByText('Confirm update')).toBeTruthy();
	credentials.set(1);
	await tick();
	expect(screen.getByText('Confirm update')).toBeTruthy();
	await view.rerender({ ...props, thread: { ...props.thread, id: 'other' } });
	expect(screen.queryByText('Confirm update')).toBeNull();
});
