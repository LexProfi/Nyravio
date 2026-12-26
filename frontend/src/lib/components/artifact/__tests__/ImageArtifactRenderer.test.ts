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
import { describe, it, expect, vi, beforeEach, afterEach } from 'vitest';
import { render, screen, fireEvent, cleanup } from '@testing-library/svelte';
import ImageArtifactRenderer from '../ImageArtifactRenderer.svelte';

beforeEach(() => {
	Object.assign(navigator, {
		clipboard: { writeText: vi.fn().mockResolvedValue(undefined) }
	});
});

afterEach(() => {
	cleanup();
});

describe('ImageArtifactRenderer', () => {
	it('shows Image label', () => {
		render(ImageArtifactRenderer, { content: 'https://example.com/photo.png', isStreaming: false });
		expect(screen.getByText('Image')).toBeTruthy();
	});

	it('renders img tag for https URL', () => {
		const { container } = render(ImageArtifactRenderer, {
			content: 'https://example.com/photo.png',
			isStreaming: false
		});
		const img = container.querySelector('img.main-image') as HTMLImageElement;
		expect(img).toBeTruthy();
		expect(img.src).toBe('https://example.com/photo.png');
	});

	it('renders img tag for data URI', () => {
		const dataUri = 'data:image/png;base64,iVBORw0KGgoAAAANSUhEUg==';
		const { container } = render(ImageArtifactRenderer, {
			content: dataUri,
			isStreaming: false
		});
		const img = container.querySelector('img.main-image') as HTMLImageElement;
		expect(img).toBeTruthy();
		expect(img.src).toBe(dataUri);
	});

	it('wraps raw base64 as data URI', () => {
		const b64 = 'iVBORw0KGgoAAAANSUhEUg==';
		const { container } = render(ImageArtifactRenderer, {
			content: b64,
			isStreaming: false
		});
		const img = container.querySelector('img.main-image') as HTMLImageElement;
		expect(img).toBeTruthy();
		expect(img.src).toContain('data:image/png;base64,');
	});

	it('shows error for unrecognized content', () => {
		render(ImageArtifactRenderer, { content: 'not an image at all!', isStreaming: false });
		expect(screen.getByText('Unrecognized image content')).toBeTruthy();
	});

	it('shows shimmer when streaming and no image', () => {
		const { container } = render(ImageArtifactRenderer, { content: '', isStreaming: true });
		expect(container.querySelector('.shimmer')).toBeTruthy();
	});

	it('shows streaming cursor when streaming with image', () => {
		const { container } = render(ImageArtifactRenderer, {
			content: 'https://example.com/photo.png',
			isStreaming: true
		});
		expect(container.querySelector('.streaming-cursor')).toBeTruthy();
	});

	it('has download button for valid image', () => {
		render(ImageArtifactRenderer, { content: 'https://example.com/photo.png', isStreaming: false });
		expect(screen.getByLabelText('Download image')).toBeTruthy();
	});

	it('has copy button', () => {
		render(ImageArtifactRenderer, { content: 'https://example.com/photo.png', isStreaming: false });
		expect(screen.getByLabelText('Copy content')).toBeTruthy();
	});

	it('copies content on copy click', async () => {
		const url = 'https://example.com/photo.png';
		render(ImageArtifactRenderer, { content: url, isStreaming: false });
		const copyBtn = screen.getByLabelText('Copy content');
		await fireEvent.click(copyBtn);
		expect(navigator.clipboard.writeText).toHaveBeenCalledWith(url);
	});

	it('image has lightbox trigger button', () => {
		const { container } = render(ImageArtifactRenderer, {
			content: 'https://example.com/photo.png',
			isStreaming: false
		});
		const btn = container.querySelector('button.lightbox-trigger') as HTMLElement;
		expect(btn).toBeTruthy();
		expect(btn.getAttribute('aria-label')).toBe('Open in lightbox');
		expect(btn.querySelector('img.main-image')).toBeTruthy();
	});

	it('opens lightbox on image click', async () => {
		const { container } = render(ImageArtifactRenderer, {
			content: 'https://example.com/photo.png',
			isStreaming: false
		});
		const btn = container.querySelector('button.lightbox-trigger') as HTMLElement;
		await fireEvent.click(btn);
		expect(container.querySelector('.lightbox-overlay')).toBeTruthy();
	});

	it('lightbox has zoom controls', async () => {
		const { container } = render(ImageArtifactRenderer, {
			content: 'https://example.com/photo.png',
			isStreaming: false
		});
		const img = container.querySelector('img.main-image') as HTMLElement;
		await fireEvent.click(img);
		expect(screen.getByLabelText('Zoom in')).toBeTruthy();
		expect(screen.getByLabelText('Zoom out')).toBeTruthy();
		expect(screen.getByLabelText('Reset zoom')).toBeTruthy();
		expect(screen.getByLabelText('Close lightbox')).toBeTruthy();
		expect(screen.getByText('100%')).toBeTruthy();
	});

	it('closes lightbox on close button click', async () => {
		const { container } = render(ImageArtifactRenderer, {
			content: 'https://example.com/photo.png',
			isStreaming: false
		});
		const img = container.querySelector('img.main-image') as HTMLElement;
		await fireEvent.click(img);
		expect(container.querySelector('.lightbox-overlay')).toBeTruthy();
		const closeBtn = screen.getByLabelText('Close lightbox');
		await fireEvent.click(closeBtn);
		expect(container.querySelector('.lightbox-overlay')).toBeNull();
	});

	it('shows empty state for empty content when not streaming', () => {
		render(ImageArtifactRenderer, { content: '', isStreaming: false });
		expect(screen.getByText('Unrecognized image content')).toBeTruthy();
	});
});

it('focuses close, traps Tab and restores the opener across repeated lightbox sessions', async () => {
	render(ImageArtifactRenderer, { content: 'https://example.com/photo.png', isStreaming: false });
	const trigger = screen.getByLabelText('Open in lightbox');
	trigger.focus();
	for (const key of ['Escape', 'click']) {
		await fireEvent.click(trigger);
		const close = screen.getByLabelText('Close lightbox');
		expect(document.activeElement).toBe(close);
		await fireEvent.keyDown(close, { key: 'Tab' });
		expect(document.activeElement).toBe(screen.getByLabelText('Zoom out'));
		if (key === 'Escape') await fireEvent.keyDown(document.activeElement!, { key });
		else await fireEvent.click(close);
		expect(screen.queryByRole('dialog')).toBeNull();
		expect(document.activeElement).toBe(trigger);
	}
});
