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
import CorrelationId from '../CorrelationId.svelte';

afterEach(() => {
	cleanup();
	vi.restoreAllMocks();
});

describe('CorrelationId', () => {
	it('renders the correlation ID text', () => {
		render(CorrelationId, { props: { correlationId: 'ERR-a3f8c2' } });
		expect(screen.getByText('Error ID: ERR-a3f8c2')).toBeTruthy();
	});

	it('has a copy button', () => {
		render(CorrelationId, { props: { correlationId: 'ERR-xyz' } });
		expect(screen.getByRole('button', { name: 'Copy error ID' })).toBeTruthy();
	});

	it('copies to clipboard on click and shows feedback', async () => {
		const writeText = vi.fn().mockResolvedValue(undefined);
		Object.assign(navigator, { clipboard: { writeText } });

		render(CorrelationId, { props: { correlationId: 'ERR-test123' } });
		const btn = screen.getByRole('button', { name: 'Copy error ID' });

		await fireEvent.click(btn);

		expect(writeText).toHaveBeenCalledWith('ERR-test123');
		expect(screen.getByText('Copied')).toBeTruthy();
	});

	it('logs correlation ID to console.debug on copy', async () => {
		const writeText = vi.fn().mockResolvedValue(undefined);
		Object.assign(navigator, { clipboard: { writeText } });
		const consoleSpy = vi.spyOn(console, 'debug').mockImplementation(() => {});

		render(CorrelationId, { props: { correlationId: 'ERR-log' } });
		await fireEvent.click(screen.getByRole('button', { name: 'Copy error ID' }));

		expect(consoleSpy).toHaveBeenCalledWith('Correlation ID: ERR-log');
	});

	it('logs to console on clipboard failure', async () => {
		const writeText = vi.fn().mockRejectedValue(new Error('denied'));
		Object.assign(navigator, { clipboard: { writeText } });
		const consoleSpy = vi.spyOn(console, 'error').mockImplementation(() => {});

		render(CorrelationId, { props: { correlationId: 'ERR-fail' } });
		await fireEvent.click(screen.getByRole('button', { name: 'Copy error ID' }));

		expect(consoleSpy).toHaveBeenCalledWith('Correlation ID (copy failed): ERR-fail');
	});
});
