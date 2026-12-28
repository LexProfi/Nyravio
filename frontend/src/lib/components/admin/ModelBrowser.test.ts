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
import { it, expect, vi, afterEach } from 'vitest';
import { render, screen, cleanup, fireEvent } from '@testing-library/svelte';

import ModelBrowser from './ModelBrowser.svelte';
import { api } from '#lib/api/client.ts';
vi.mock('#lib/api/client.ts', () => ({ api: { get: vi.fn() } }));
afterEach(() => {
	cleanup();
	vi.resetAllMocks();
});
const chat = { id: 'studio', name: 'Studio', running: 4096, reported: 32768 };
const page = { status: 'OK', items: [chat] };
it('never submits a model form when browsing or using the running window', async () => {
	const form = document.createElement('form');
	document.body.appendChild(form);
	const submit = vi.fn((e: Event) => e.preventDefault());
	form.addEventListener('submit', submit);
	const onlimit = vi.fn();
	vi.mocked(api.get).mockResolvedValue(page);
	render(ModelBrowser, {
		target: form,
		props: { index: 2, local: true, selected: 'studio', onpick: vi.fn(), onlimit }
	});
	await fireEvent.click(screen.getByLabelText(/Ollama native API/));
	await fireEvent.click(screen.getByText('Browse models'));
	await fireEvent.click(await screen.findByText('studio · Studio'));
	await fireEvent.click(await screen.findByText('Use running context'));
	expect(onlimit).toHaveBeenCalledWith('4096');
	expect(submit).not.toHaveBeenCalled();
	expect(api.get).toHaveBeenCalledTimes(2);
	expect(vi.mocked(api.get).mock.calls[1][0]).toContain('/2/models?ollama=true&id=studio');
	form.remove();
});
it('aborts discovery on unmount', async () => {
	vi.mocked(api.get).mockReturnValue(new Promise(() => {}));
	const { unmount } = render(ModelBrowser, {
		props: { index: 2, local: false, selected: '', onpick: vi.fn(), onlimit: vi.fn() }
	});
	await fireEvent.click(screen.getByText('Browse models'));
	const signal = vi.mocked(api.get).mock.calls[0][2];
	unmount();
	expect(signal?.aborted).toBe(true);
});
it('requests missing limits only for the selected item and drops superseded details', async () => {
	const get = vi
		.mocked(api.get)
		.mockResolvedValueOnce(page)
		.mockResolvedValueOnce({ ...page, partial: true, items: [{ ...chat, output: 512 }] });
	const onlimit = vi.fn();
	const props = { index: 2, local: false, selected: 'studio', onpick: vi.fn(), onlimit };
	const { rerender } = render(ModelBrowser, { props });
	await fireEvent.click(screen.getByText('Browse models'));
	await fireEvent.click(await screen.findByText('studio · Studio'));
	expect(get).toHaveBeenCalledTimes(1);
	await fireEvent.click(screen.getByText('Get model details'));
	await fireEvent.click(await screen.findByText('Use output limit'));
	expect(onlimit).toHaveBeenCalledWith('512', 'output');
	expect(screen.getByText(/Partial metadata/)).toBeTruthy();
	expect(screen.queryByText('Get model details')).toBeNull();
	await rerender({ ...props, selected: 'other' });
	expect(screen.queryByText('Use output limit')).toBeNull();
	expect(get).toHaveBeenCalledTimes(2);
});
it('ignores late native metadata after manual selection changes', async () => {
	const late = Promise.withResolvers<typeof page>();
	const get = vi.mocked(api.get).mockResolvedValueOnce(page).mockReturnValueOnce(late.promise);
	const props = { index: 2, local: true, selected: 'studio', onpick: vi.fn(), onlimit: vi.fn() };
	const { rerender } = render(ModelBrowser, { props });
	await fireEvent.click(screen.getByLabelText(/Ollama native API/));
	await fireEvent.click(screen.getByText('Browse models'));
	await fireEvent.click(await screen.findByText('studio · Studio'));
	await rerender({ ...props, selected: 'manual' });
	expect(get.mock.calls[1][2]?.aborted).toBe(true);
	late.resolve(page);
	await late.promise;
	expect(props.onpick).not.toHaveBeenCalled();
});
