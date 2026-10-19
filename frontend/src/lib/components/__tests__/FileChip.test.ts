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
import FileChip from '../FileChip.svelte';
import type { FileAttachment } from '#lib/upload/types.ts';

function makeAttachment(overrides: Partial<FileAttachment> = {}): FileAttachment {
	return {
		localId: 'local-1',
		file: new File([''], 'test.txt', { type: 'text/plain' }),
		name: 'document.pdf',
		size: 2048,
		contentType: 'application/pdf',
		state: 'ready',
		progress: 100,
		speed: 0,
		error: null,
		serverId: 'server-1',
		thumbnailUrl: null,
		...overrides
	};
}

describe('FileChip', () => {
	it('renders filename and size', () => {
		const attachment = makeAttachment();
		render(FileChip, { attachment, onremove: vi.fn() });
		expect(screen.getByText('document.pdf')).toBeTruthy();
		expect(screen.getByText('2.0 KB')).toBeTruthy();
	});

	it('truncates long filenames', () => {
		const attachment = makeAttachment({ name: 'very-long-filename-that-exceeds-limit.pdf' });
		render(FileChip, { attachment, onremove: vi.fn() });
		const nameEl = screen.getByTitle('very-long-filename-that-exceeds-limit.pdf');
		expect(nameEl.textContent).toContain('…');
	});

	it('shows progress during upload', () => {
		const attachment = makeAttachment({ state: 'uploading', progress: 45 });
		render(FileChip, { attachment, onremove: vi.fn() });
		expect(screen.getByText('45%')).toBeTruthy();
	});

	it('shows error when failed', () => {
		const attachment = makeAttachment({ state: 'failed', error: 'Network error' });
		render(FileChip, { attachment, onremove: vi.fn() });
		expect(screen.getByText('Network error')).toBeTruthy();
	});

	it('calls onremove when remove button is clicked', async () => {
		const onremove = vi.fn();
		const attachment = makeAttachment();
		render(FileChip, { attachment, onremove });
		await fireEvent.click(screen.getByLabelText('Remove document.pdf'));
		expect(onremove).toHaveBeenCalledWith('local-1');
	});

	it('shows cancel label during upload', () => {
		const attachment = makeAttachment({ state: 'uploading', progress: 30 });
		render(FileChip, { attachment, onremove: vi.fn() });
		expect(screen.getByLabelText('Cancel upload of document.pdf')).toBeTruthy();
	});

	it('shows retry button when failed and onretry provided', () => {
		const attachment = makeAttachment({ state: 'failed', error: 'Error' });
		render(FileChip, { attachment, onremove: vi.fn(), onretry: vi.fn() });
		expect(screen.getByLabelText('Retry upload of document.pdf')).toBeTruthy();
	});

	it('calls onretry when retry button is clicked', async () => {
		const onretry = vi.fn();
		const attachment = makeAttachment({ state: 'failed', error: 'Error' });
		render(FileChip, { attachment, onremove: vi.fn(), onretry });
		await fireEvent.click(screen.getByLabelText('Retry upload of document.pdf'));
		expect(onretry).toHaveBeenCalledWith('local-1');
	});

	it('has failed class when state is failed', () => {
		const attachment = makeAttachment({ state: 'failed', error: 'Error' });
		const { container } = render(FileChip, { attachment, onremove: vi.fn() });
		expect(container.querySelector('.file-chip.failed')).toBeTruthy();
	});

	it('shows progress bar during upload', () => {
		const attachment = makeAttachment({ state: 'uploading', progress: 60 });
		const { container } = render(FileChip, { attachment, onremove: vi.fn() });
		const progressBar = container.querySelector('.chip-progress') as HTMLElement;
		expect(progressBar).toBeTruthy();
		expect(progressBar.style.width).toBe('60%');
	});
});
