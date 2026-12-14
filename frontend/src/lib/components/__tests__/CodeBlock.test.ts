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
import { describe, it, expect, vi, beforeEach } from 'vitest';
import { render, screen, fireEvent, waitFor } from '@testing-library/svelte';
import CodeBlock from '../CodeBlock.svelte';

beforeEach(() => {
	Object.assign(navigator, {
		clipboard: { writeText: vi.fn().mockResolvedValue(undefined) }
	});
});

describe('CodeBlock', () => {
	it('renders code content', () => {
		render(CodeBlock, { code: 'const x = 1;', language: 'ts' });
		expect(screen.getByText('const x = 1;')).toBeTruthy();
	});

	it('displays language label when provided', () => {
		render(CodeBlock, { code: 'hello', language: 'python' });
		expect(screen.getByText('python')).toBeTruthy();
	});

	it('omits language label when not provided', () => {
		const { container } = render(CodeBlock, { code: 'hello' });
		expect(container.querySelector('.code-lang')).toBeNull();
	});

	it('copies code to clipboard on button click', async () => {
		render(CodeBlock, { code: 'copy me', language: 'js' });
		const copyBtn = screen.getByLabelText('Copy code');
		await fireEvent.click(copyBtn);
		expect(navigator.clipboard.writeText).toHaveBeenCalledWith('copy me');
	});

	it('shows line numbers for 3+ lines', () => {
		const code = 'line1\nline2\nline3';
		render(CodeBlock, { code, language: '' });
		expect(screen.getByText('1')).toBeTruthy();
		expect(screen.getByText('2')).toBeTruthy();
		expect(screen.getByText('3')).toBeTruthy();
	});

	it('hides line numbers for fewer than 3 lines', () => {
		render(CodeBlock, { code: 'one\ntwo', language: '' });
		expect(screen.queryByText('1')).toBeNull();
	});

	it('shows expand button for long code blocks', () => {
		const code = Array.from({ length: 50 }, (_, i) => `line ${i + 1}`).join('\n');
		render(CodeBlock, { code, language: '' });
		expect(screen.getByText(/Show all/)).toBeTruthy();
	});

	it('does not show expand button for short code blocks', () => {
		render(CodeBlock, { code: 'short', language: '' });
		expect(screen.queryByText(/Show all/)).toBeNull();
	});

	it('shows copied indicator only after clipboard write resolves', async () => {
		let resolveWrite!: () => void;
		const writeText = vi.fn(
			() =>
				new Promise<void>((resolve) => {
					resolveWrite = resolve;
				})
		);
		Object.assign(navigator, { clipboard: { writeText } });

		render(CodeBlock, { code: 'const a = 1;', language: 'ts' });
		await fireEvent.click(screen.getByLabelText('Copy code'));

		expect(screen.queryByLabelText('Copied')).toBeNull();

		resolveWrite();
		await waitFor(() => {
			expect(screen.getByLabelText('Copied')).toBeTruthy();
		});
	});

	it('shows failure feedback when clipboard write is rejected', async () => {
		Object.assign(navigator, {
			clipboard: { writeText: vi.fn().mockRejectedValue(new Error('Permission denied')) }
		});

		render(CodeBlock, { code: 'const a = 1;', language: 'ts' });
		await fireEvent.click(screen.getByLabelText('Copy code'));

		await waitFor(() => {
			expect(screen.getByLabelText('Failed to copy')).toBeTruthy();
		});
		expect(screen.queryByLabelText('Copied')).toBeNull();
	});

	it('handles unavailable Clipboard API without throwing', async () => {
		Object.defineProperty(navigator, 'clipboard', {
			value: undefined,
			configurable: true
		});

		render(CodeBlock, { code: 'const a = 1;', language: 'ts' });
		await fireEvent.click(screen.getByLabelText('Copy code'));

		await waitFor(() => {
			expect(screen.getByLabelText('Failed to copy')).toBeTruthy();
		});
		expect(screen.queryByLabelText('Copied')).toBeNull();
	});

	it('allows retrying copy after a failed attempt', async () => {
		const writeText = vi
			.fn()
			.mockRejectedValueOnce(new Error('Blocked'))
			.mockResolvedValueOnce(undefined);
		Object.assign(navigator, { clipboard: { writeText } });

		render(CodeBlock, { code: 'retry me', language: 'ts' });
		await fireEvent.click(screen.getByLabelText('Copy code'));

		await waitFor(() => {
			expect(screen.getByLabelText('Failed to copy')).toBeTruthy();
		});

		await fireEvent.click(screen.getByLabelText('Failed to copy'));

		await waitFor(() => {
			expect(screen.getByLabelText('Copied')).toBeTruthy();
		});
		expect(writeText).toHaveBeenCalledTimes(2);
	});
});
