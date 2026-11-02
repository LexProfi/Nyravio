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
import { render, screen, cleanup, fireEvent, waitFor } from '@testing-library/svelte';

const mockPost = vi.fn();

vi.mock('#lib/api/client.ts', () => ({
	api: {
		post: (...args: unknown[]) => mockPost(...args)
	}
}));

vi.mock('#lib/stores/reducedMotion.svelte.ts', () => ({
	reducedMotionStore: { active: true }
}));

vi.mock('#lib/auth/service.svelte.ts', () => ({
	authService: {
		get user() {
			return null;
		},
		get isAuthenticated() {
			return false;
		},
		get isInitialized() {
			return true;
		}
	}
}));

import ForgotPasswordPage from '../../../routes/(auth)/forgot-password/+page.svelte';

afterEach(() => {
	cleanup();
	vi.clearAllMocks();
});

describe('ForgotPasswordPage', () => {
	it('renders email form initially', () => {
		render(ForgotPasswordPage);
		expect(screen.getByText('Reset your password')).toBeTruthy();
		expect(screen.getByLabelText('Email')).toBeTruthy();
		expect(screen.getByText('Send reset link')).toBeTruthy();
	});

	it('shows email validation error for invalid email', async () => {
		render(ForgotPasswordPage);
		const emailInput = screen.getByLabelText('Email') as HTMLInputElement;
		await fireEvent.input(emailInput, { target: { value: 'notanemail' } });
		expect(screen.getByText('Enter a valid email address')).toBeTruthy();
	});

	it('submit button is disabled when email is empty', () => {
		render(ForgotPasswordPage);
		const btn = screen.getByText('Send reset link').closest('button')!;
		expect(btn.disabled).toBe(true);
	});

	it('submit button is enabled with valid email', async () => {
		render(ForgotPasswordPage);
		const emailInput = screen.getByLabelText('Email') as HTMLInputElement;
		await fireEvent.input(emailInput, { target: { value: 'user@example.com' } });
		const btn = screen.getByText('Send reset link').closest('button')!;
		expect(btn.disabled).toBe(false);
	});

	it('calls API on submit and shows success view', async () => {
		mockPost.mockResolvedValue(undefined);
		render(ForgotPasswordPage);

		const emailInput = screen.getByLabelText('Email') as HTMLInputElement;
		await fireEvent.input(emailInput, { target: { value: 'user@example.com' } });
		await fireEvent.submit(screen.getByText('Send reset link').closest('form')!);

		await waitFor(() => {
			expect(mockPost).toHaveBeenCalledWith(
				'/api/auth/password-reset/request',
				{ email: 'user@example.com' },
				true
			);
		});

		expect(screen.getByText('Check your email')).toBeTruthy();
		expect(screen.getByText(/user@example\.com/)).toBeTruthy();
	});

	it('shows network error when API fails', async () => {
		mockPost.mockRejectedValue(new Error('Network error'));
		render(ForgotPasswordPage);

		const emailInput = screen.getByLabelText('Email') as HTMLInputElement;
		await fireEvent.input(emailInput, { target: { value: 'user@example.com' } });
		await fireEvent.submit(screen.getByText('Send reset link').closest('form')!);

		await waitFor(() => {
			expect(screen.getByText('Unable to connect to the server. Please try again.')).toBeTruthy();
		});
	});

	it('has back to sign in link', () => {
		render(ForgotPasswordPage);
		const link = screen.getByText('Back to sign in') as HTMLAnchorElement;
		expect(link.getAttribute('href')).toBe('/login');
	});
});
