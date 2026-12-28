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
vi.mock('#lib/api/client.ts', () => ({ fetchImageUrl: async () => 'blob:local' }));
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
