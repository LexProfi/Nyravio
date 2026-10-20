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
import StreamingError from '../StreamingError.svelte';
import type { StreamingErrorInfo } from '../types.ts';

afterEach(() => {
	cleanup();
});

describe('StreamingError', () => {
	describe('pre-stream', () => {
		const preStreamError: StreamingErrorInfo = {
			phase: 'pre-stream',
			message: 'Failed to connect to model'
		};

		it('renders error message', () => {
			render(StreamingError, {
				props: { error: preStreamError, onretry: () => {} }
			});
			expect(screen.getByText('Failed to connect to model')).toBeTruthy();
		});

		it('has role alert', () => {
			render(StreamingError, {
				props: { error: preStreamError, onretry: () => {} }
			});
			expect(screen.getByRole('alert')).toBeTruthy();
		});

		it('shows retry button', () => {
			render(StreamingError, {
				props: { error: preStreamError, onretry: () => {} }
			});
			expect(screen.getByRole('button', { name: 'Retry' })).toBeTruthy();
		});

		it('calls onretry when retry clicked', async () => {
			const onretry = vi.fn();
			render(StreamingError, {
				props: { error: preStreamError, onretry }
			});
			await fireEvent.click(screen.getByRole('button', { name: 'Retry' }));
			expect(onretry).toHaveBeenCalledOnce();
		});

		it('does not show keep partial button', () => {
			render(StreamingError, {
				props: { error: preStreamError, onretry: () => {} }
			});
			expect(screen.queryByRole('button', { name: 'Keep partial' })).toBeNull();
		});

		it('shows correlation ID when present', () => {
			const error: StreamingErrorInfo = {
				phase: 'pre-stream',
				message: 'Server error',
				correlationId: 'ERR-abc123'
			};
			render(StreamingError, {
				props: { error, onretry: () => {} }
			});
			expect(screen.getByText('Error ID: ERR-abc123')).toBeTruthy();
		});
	});

	describe('mid-stream', () => {
		const midStreamError: StreamingErrorInfo = {
			phase: 'mid-stream',
			message: 'Connection lost during response'
		};

		it('renders error message', () => {
			render(StreamingError, {
				props: { error: midStreamError, onretry: () => {}, onkeeppartial: () => {} }
			});
			expect(screen.getByText('Connection lost during response')).toBeTruthy();
		});

		it('shows both retry and keep partial buttons', () => {
			render(StreamingError, {
				props: { error: midStreamError, onretry: () => {}, onkeeppartial: () => {} }
			});
			expect(screen.getByRole('button', { name: 'Retry' })).toBeTruthy();
			expect(screen.getByRole('button', { name: 'Keep partial' })).toBeTruthy();
		});

		it('calls onkeeppartial when keep partial clicked', async () => {
			const onkeeppartial = vi.fn();
			render(StreamingError, {
				props: { error: midStreamError, onretry: () => {}, onkeeppartial }
			});
			await fireEvent.click(screen.getByRole('button', { name: 'Keep partial' }));
			expect(onkeeppartial).toHaveBeenCalledOnce();
		});

		it('does not show keep partial when callback not provided', () => {
			render(StreamingError, {
				props: { error: midStreamError, onretry: () => {} }
			});
			expect(screen.queryByRole('button', { name: 'Keep partial' })).toBeNull();
		});
	});
});
