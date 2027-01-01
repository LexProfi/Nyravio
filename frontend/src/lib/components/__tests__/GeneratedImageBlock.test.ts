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
import { expect, it, vi } from 'vitest';
import { fireEvent, render, screen, cleanup } from '@testing-library/svelte';
import GeneratedImageBlock from '../GeneratedImageBlock.svelte';
vi.mock('svelte/transition', () => ({
	fade: () => ({ duration: 0 }),
	fly: () => ({ duration: 0 })
}));
const remove = vi.hoisted(() => vi.fn());
vi.mock('#lib/api/client.ts', () => ({
	api: { delete: remove },
	fetchImageUrl: async () => 'blob:local'
}));
it('closes only the active gallery and restores its trigger', async () => {
	const outer = vi.fn();
	window.addEventListener('keydown', outer);
	vi.stubGlobal('URL', { revokeObjectURL: vi.fn() });
	try {
		render(GeneratedImageBlock, {
			images: [{ imageId: 'i', url: '', mimeType: 'image/png', width: 1, height: 1, byteSize: 10 }]
		});
		const open = await screen.findByLabelText('View full size');
		open.focus();
		await fireEvent.click(open);
		const close = screen.getByLabelText('Close lightbox');
		expect(document.activeElement).toBe(close);
		await fireEvent.keyDown(close, { key: 'Escape' });
		expect(screen.queryByRole('dialog')).toBeNull();
		expect(document.activeElement).toBe(open);
		expect(outer).not.toHaveBeenCalled();
		await fireEvent.keyDown(open, { key: 'Escape' });
		expect(outer).toHaveBeenCalledTimes(1);
	} finally {
		cleanup();
		vi.unstubAllGlobals();
		window.removeEventListener('keydown', outer);
	}
});

it('waits for decode and requires confirmation before deleting the stored image', async () => {
	let ready!: () => void;
	const decoded = new Promise<void>((resolve) => (ready = resolve));
	vi.stubGlobal(
		'Image',
		class {
			decode = () => decoded;
		}
	);
	vi.stubGlobal('URL', { revokeObjectURL: vi.fn() });
	try {
		const { container } = render(GeneratedImageBlock, {
			images: [{ imageId: 'a', url: '', mimeType: 'image/png', width: 1, height: 1, byteSize: 10 }]
		});
		await Promise.resolve();
		expect(container.querySelector('.image-placeholder.loading')).toBeTruthy();
		expect(screen.queryByRole('img')).toBeNull();
		ready();
		const menu = await screen.findByLabelText('More actions');
		await fireEvent.click(menu);
		await fireEvent.click(screen.getByText('Delete image'));
		await fireEvent.click(screen.getByText('Cancel'));
		expect(remove).not.toHaveBeenCalled();
		await fireEvent.click(menu);
		await fireEvent.click(screen.getByText('Delete image'));
		await fireEvent.click(screen.getByRole('button', { name: 'Delete image' }));
		expect(remove).toHaveBeenCalledWith('/api/images/a');
		expect(await screen.findByText(/removed/i)).toBeTruthy();
		expect(screen.queryByRole('img')).toBeNull();
	} finally {
		cleanup();
		vi.unstubAllGlobals();
	}
});

it('keeps decoded URLs across metadata updates and releases only removed items', async () => {
	const revokeObjectURL = vi.fn();
	vi.stubGlobal('URL', { revokeObjectURL });
	try {
		const images = ['west', 'east'].map((imageId) => ({
			imageId,
			url: '',
			mimeType: 'image/png',
			width: 100,
			height: 100,
			byteSize: 30
		}));
		const { rerender, unmount } = render(GeneratedImageBlock, { images });
		const initial = await screen.findByAltText('Generated image 2');
		await rerender({ images: images.map((i) => ({ ...i })) });
		expect(screen.getByAltText('Generated image 2')).toBe(initial);
		expect(revokeObjectURL).not.toHaveBeenCalled();
		await rerender({ images: images.slice(1) });
		expect(screen.getByAltText('Generated image 1')).toBe(initial);
		expect(revokeObjectURL).toHaveBeenCalledTimes(1);
		unmount();
		expect(revokeObjectURL).toHaveBeenCalledTimes(2);
	} finally {
		cleanup();
		vi.unstubAllGlobals();
	}
});
