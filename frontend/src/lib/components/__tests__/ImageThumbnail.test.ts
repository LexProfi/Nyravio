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
import { describe, it, expect, vi } from 'vitest';
import { render, screen, fireEvent } from '@testing-library/svelte';
import ImageThumbnail from '../ImageThumbnail.svelte';
import type { FileAttachment } from '#lib/upload/types.ts';

function makeImageAttachment(overrides: Partial<FileAttachment> = {}): FileAttachment {
	return {
		localId: 'img-1',
		file: new File([''], 'photo.png', { type: 'image/png' }),
		name: 'photo.png',
		size: 4096,
		contentType: 'image/png',
		state: 'ready',
		progress: 100,
		speed: 0,
		error: null,
		serverId: 'server-img-1',
		thumbnailUrl: 'blob:thumb-url',
		...overrides
	};
}

describe('ImageThumbnail', () => {
	it('renders thumbnail image', () => {
		const attachment = makeImageAttachment();
		render(ImageThumbnail, { attachment, onremove: vi.fn() });
		const img = screen.getByAltText('photo.png') as HTMLImageElement;
		expect(img).toBeTruthy();
		expect(img.src).toContain('blob:thumb-url');
	});

	it('shows progress overlay during upload', () => {
		const attachment = makeImageAttachment({ state: 'uploading', progress: 50 });
		render(ImageThumbnail, { attachment, onremove: vi.fn() });
		expect(screen.getByText('50%')).toBeTruthy();
	});

	it('does not show progress overlay when ready', () => {
		const attachment = makeImageAttachment();
		const { container } = render(ImageThumbnail, { attachment, onremove: vi.fn() });
		expect(container.querySelector('.thumbnail-overlay')).toBeNull();
	});

	it('shows error overlay when failed', () => {
		const attachment = makeImageAttachment({ state: 'failed', error: 'Upload error' });
		const { container } = render(ImageThumbnail, { attachment, onremove: vi.fn() });
		expect(container.querySelector('.failed-overlay')).toBeTruthy();
	});

	it('has remove button with correct label', () => {
		const attachment = makeImageAttachment();
		render(ImageThumbnail, { attachment, onremove: vi.fn() });
		expect(screen.getByLabelText('Remove photo.png')).toBeTruthy();
	});

	it('calls onremove when remove button is clicked', async () => {
		const onremove = vi.fn();
		const attachment = makeImageAttachment();
		render(ImageThumbnail, { attachment, onremove });
		await fireEvent.click(screen.getByLabelText('Remove photo.png'));
		expect(onremove).toHaveBeenCalledWith('img-1');
	});

	it('has failed class when failed', () => {
		const attachment = makeImageAttachment({ state: 'failed', error: 'Error' });
		const { container } = render(ImageThumbnail, { attachment, onremove: vi.fn() });
		expect(container.querySelector('.thumbnail-container.failed')).toBeTruthy();
	});
});
