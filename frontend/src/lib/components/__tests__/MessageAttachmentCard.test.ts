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
import MessageAttachmentCard from '../MessageAttachmentCard.svelte';
import type { AttachmentInfo } from '#lib/chat/types.ts';

vi.mock('#lib/api/client.ts', () => ({
	downloadFile: vi.fn().mockResolvedValue(undefined)
}));

function makeAttachmentInfo(overrides: Partial<AttachmentInfo> = {}): AttachmentInfo {
	return {
		fileId: 'file-1',
		originalFilename: 'report.pdf',
		fileSize: 102400,
		contentType: 'application/pdf',
		...overrides
	};
}

describe('MessageAttachmentCard', () => {
	it('renders filename', () => {
		const attachment = makeAttachmentInfo();
		render(MessageAttachmentCard, { attachment });
		expect(screen.getByText('report.pdf')).toBeTruthy();
	});

	it('renders file size', () => {
		const attachment = makeAttachmentInfo();
		render(MessageAttachmentCard, { attachment });
		expect(screen.getByText('100.0 KB')).toBeTruthy();
	});

	it('has download button with correct label', () => {
		const attachment = makeAttachmentInfo();
		render(MessageAttachmentCard, { attachment });
		expect(screen.getByLabelText('Download report.pdf')).toBeTruthy();
	});

	it('calls downloadFile on click', async () => {
		const { downloadFile } = await import('#lib/api/client.ts');
		const attachment = makeAttachmentInfo();
		render(MessageAttachmentCard, { attachment });
		await fireEvent.click(screen.getByLabelText('Download report.pdf'));
		expect(downloadFile).toHaveBeenCalledWith('file-1', 'report.pdf');
	});

	it('renders with image content type', () => {
		const attachment = makeAttachmentInfo({
			contentType: 'image/png',
			originalFilename: 'screenshot.png'
		});
		render(MessageAttachmentCard, { attachment });
		expect(screen.getByText('screenshot.png')).toBeTruthy();
	});
});
