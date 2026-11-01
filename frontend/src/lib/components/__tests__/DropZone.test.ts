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
import { describe, it, expect, vi, afterEach } from 'vitest';
import { render, screen, cleanup, fireEvent } from '@testing-library/svelte';
import DropZone from '../DropZone.svelte';

afterEach(() => {
	cleanup();
});

function makeFile(name = 'test.pdf'): File {
	return new File(['content'], name, { type: 'application/pdf' });
}

function makeDataTransfer(files: File[]) {
	return { files } as unknown as DataTransfer;
}

describe('DropZone', () => {
	it('renders with instructional text', () => {
		render(DropZone, { ondrop: vi.fn() });
		expect(screen.getByText('Drop files here or click to browse')).toBeTruthy();
	});

	it('shows drag-over visual state on dragenter', async () => {
		render(DropZone, { ondrop: vi.fn() });
		const zone = screen.getByRole('button', { name: /drop files/i });
		await fireEvent.dragEnter(zone);
		expect(zone.classList.contains('dropzone-active')).toBe(true);
	});

	it('removes drag-over state on dragleave', async () => {
		render(DropZone, { ondrop: vi.fn() });
		const zone = screen.getByRole('button', { name: /drop files/i });
		await fireEvent.dragEnter(zone);
		expect(zone.classList.contains('dropzone-active')).toBe(true);
		await fireEvent.dragLeave(zone, { relatedTarget: null });
		expect(zone.classList.contains('dropzone-active')).toBe(false);
	});

	it('calls ondrop with files on drop event', async () => {
		const ondrop = vi.fn();
		render(DropZone, { ondrop });
		const zone = screen.getByRole('button', { name: /drop files/i });
		const file = makeFile();
		await fireEvent.drop(zone, { dataTransfer: makeDataTransfer([file]) });
		expect(ondrop).toHaveBeenCalledTimes(1);
		expect(ondrop.mock.calls[0][0]).toHaveLength(1);
		expect(ondrop.mock.calls[0][0][0].name).toBe('test.pdf');
	});

	it('calls ondrop with files from file input change', async () => {
		const ondrop = vi.fn();
		render(DropZone, { ondrop });
		const input = document.querySelector('input[type="file"]') as HTMLInputElement;
		expect(input).toBeTruthy();
		const file = makeFile('doc.txt');
		Object.defineProperty(input, 'files', { value: [file], writable: false, configurable: true });
		await fireEvent.change(input);
		expect(ondrop).toHaveBeenCalledTimes(1);
	});

	it('does not accept drops when disabled', async () => {
		const ondrop = vi.fn();
		render(DropZone, { ondrop, disabled: true });
		const zone = screen.getByRole('button', { name: /drop files/i });
		const file = makeFile();
		await fireEvent.drop(zone, { dataTransfer: makeDataTransfer([file]) });
		expect(ondrop).not.toHaveBeenCalled();
	});

	it('shows uploading state with spinner', () => {
		render(DropZone, { ondrop: vi.fn(), uploading: true });
		expect(screen.queryByText('Drop files here or click to browse')).toBeNull();
	});

	it('has disabled styling when disabled', () => {
		render(DropZone, { ondrop: vi.fn(), disabled: true });
		const zone = screen.getByRole('button', { name: /drop files/i });
		expect(zone.classList.contains('dropzone-disabled')).toBe(true);
	});

	it('prevents default on dragover', async () => {
		render(DropZone, { ondrop: vi.fn() });
		const zone = screen.getByRole('button', { name: /drop files/i });
		const event = new Event('dragover', { bubbles: true, cancelable: true });
		zone.dispatchEvent(event);
		expect(event.defaultPrevented).toBe(true);
	});
});
