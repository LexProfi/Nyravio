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
import { render, screen, fireEvent } from '@testing-library/svelte';
import { it, expect, vi } from 'vitest';
import { api } from '#lib/api/client.ts';
import SourcePanel from '../SourcePanel.svelte';
vi.mock('$app/navigation', () => ({ goto: vi.fn() }));
vi.mock('#lib/api/client.ts', () => ({ api: { get: vi.fn() } }));
const props = { threadId: 'thread', messageId: 'answer', sources: [], html: '' };
it('omits empty evidence and does not fetch during history hydration', () => {
	render(SourcePanel, { props });
	expect(screen.queryByRole('button')).toBeNull();
	expect(api.get).not.toHaveBeenCalled();
});
it('discards private context on collapse and checks access on every reopen', async () => {
	const proof = {
		web: [],
		activity: [],
		limited: true,
		rounds: [{ number: 1, web: [], memory: 2, documents: 1, conversations: 0, recalled: 0 }]
	};
	vi.mocked(api.get)
		.mockResolvedValueOnce({
			documents: [
				{
					fileName: 'Plan.txt',
					fileId: 'file',
					version: 'v',
					path: 'link',
					rounds: [1],
					start: 0,
					end: 10,
					cited: true
				}
			],
			conversations: []
		})
		.mockResolvedValueOnce({ documents: [], conversations: [] });
	render(SourcePanel, { props: { ...props, proof } });
	const toggle = screen.getByRole('button', { name: /Partial history/ });
	expect(api.get).not.toHaveBeenCalled();
	await fireEvent.click(toggle);
	expect(await screen.findByText(/Plan.txt · Characters/)).toBeTruthy();
	expect(screen.getByText(/Only part/)).toBeTruthy();
	expect(screen.getByText(/Last recorded request · 2 automatic facts/)).toBeTruthy();
	await fireEvent.click(toggle);
	expect(screen.queryByText(/Plan.txt/)).toBeNull();
	await fireEvent.click(toggle);
	expect(await screen.findByText(/no longer available/)).toBeTruthy();
	expect(screen.queryByText(/Plan.txt/)).toBeNull();
	expect(api.get).toHaveBeenCalledTimes(2);
});
