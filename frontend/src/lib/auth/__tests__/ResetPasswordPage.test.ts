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
import { describe, it, expect, vi, afterEach, beforeEach } from 'vitest';
import { render, screen, cleanup, fireEvent, waitFor } from '@testing-library/svelte';

const mockPost = vi.fn();

vi.mock('#lib/api/client.ts', () => ({
	api: {
		post: (...args: unknown[]) => mockPost(...args)
	}
}));

vi.mock('#lib/api/types.ts', () => {
	class HttpError extends Error {
		status: number;
		body: { status: number; message: string };
		constructor(status: number, body: { status: number; message: string }) {
			super(body.message ?? 'error');
			this.status = status;
			this.body = body;
		}
	}
	return { HttpError };
});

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

let mockSearchParams = new URLSearchParams('token=test-token-123');

vi.mock('$app/state', () => ({
	page: {
		get url() {
			return new URL(`http://localhost/reset-password?${mockSearchParams.toString()}`);
		}
	}
}));

vi.mock('$app/navigation', () => ({
	goto: vi.fn()
}));

import ResetPasswordPage from '../../../routes/(auth)/reset-password/+page.svelte';
import { goto } from '$app/navigation';

afterEach(() => {
	cleanup();
	vi.clearAllMocks();
});

beforeEach(() => {
	mockSearchParams = new URLSearchParams('token=test-token-123');
});

describe('ResetPasswordPage', () => {
	it('shows invalid link state when no token', () => {
		mockSearchParams = new URLSearchParams();
		render(ResetPasswordPage);
		expect(screen.getByText('Invalid reset link')).toBeTruthy();
		expect(screen.getByText('Request a new link')).toBeTruthy();
	});

	it('renders password form when token is present', () => {
		render(ResetPasswordPage);
		expect(screen.getByText('Set a new password')).toBeTruthy();
		expect(screen.getByLabelText('New password')).toBeTruthy();
		expect(screen.getByLabelText('Confirm password')).toBeTruthy();
		expect(screen.getByText('Reset password')).toBeTruthy();
	});

	it('shows password length error for short password', async () => {
		render(ResetPasswordPage);
		const pwInput = screen.getByLabelText('New password') as HTMLInputElement;
		await fireEvent.input(pwInput, { target: { value: 'short' } });
		expect(screen.getByText('Password must be at least 8 characters')).toBeTruthy();
	});

	it('shows error when password has no digit', async () => {
		render(ResetPasswordPage);
		const pwInput = screen.getByLabelText('New password') as HTMLInputElement;
		await fireEvent.input(pwInput, { target: { value: 'abcdefghi' } });
		expect(
			screen.getByText('Password must contain at least one letter and one digit')
		).toBeTruthy();
	});

	it('shows mismatch error when passwords differ', async () => {
		render(ResetPasswordPage);
		const pwInput = screen.getByLabelText('New password') as HTMLInputElement;
		const confirmInput = screen.getByLabelText('Confirm password') as HTMLInputElement;
		await fireEvent.input(pwInput, { target: { value: 'ValidPass1' } });
		await fireEvent.input(confirmInput, { target: { value: 'Different1' } });
		expect(screen.getByText('Passwords do not match')).toBeTruthy();
	});

	it('submit button disabled until form is valid', async () => {
		render(ResetPasswordPage);
		const btn = screen.getByText('Reset password').closest('button')!;
		expect(btn.disabled).toBe(true);

		const pwInput = screen.getByLabelText('New password') as HTMLInputElement;
		const confirmInput = screen.getByLabelText('Confirm password') as HTMLInputElement;
		await fireEvent.input(pwInput, { target: { value: 'ValidPass1' } });
		await fireEvent.input(confirmInput, { target: { value: 'ValidPass1' } });
		expect(btn.disabled).toBe(false);
	});

	it('calls API and shows success on submit', async () => {
		mockPost.mockResolvedValue(undefined);
		render(ResetPasswordPage);

		const pwInput = screen.getByLabelText('New password') as HTMLInputElement;
		const confirmInput = screen.getByLabelText('Confirm password') as HTMLInputElement;
		await fireEvent.input(pwInput, { target: { value: 'NewPass123' } });
		await fireEvent.input(confirmInput, { target: { value: 'NewPass123' } });
		await fireEvent.submit(screen.getByText('Reset password').closest('form')!);

		await waitFor(() => {
			expect(mockPost).toHaveBeenCalledWith(
				'/api/auth/password-reset/confirm',
				{ token: 'test-token-123', newPassword: 'NewPass123' },
				true
			);
		});

		expect(screen.getByText('Password updated')).toBeTruthy();
	});

	it('shows password policy error from backend', async () => {
		const { HttpError } = await import('#lib/api/types.ts');
		mockPost.mockRejectedValue(
			new HttpError(400, {
				status: 400,
				message: 'New password must not match any of the last 5 passwords'
			})
		);
		render(ResetPasswordPage);

		const pwInput = screen.getByLabelText('New password') as HTMLInputElement;
		const confirmInput = screen.getByLabelText('Confirm password') as HTMLInputElement;
		await fireEvent.input(pwInput, { target: { value: 'NewPass123' } });
		await fireEvent.input(confirmInput, { target: { value: 'NewPass123' } });
		await fireEvent.submit(screen.getByText('Reset password').closest('form')!);

		await waitFor(() => {
			expect(
				screen.getByText('New password must not match any of the last 5 passwords')
			).toBeTruthy();
		});
	});

	it('shows network error when API unreachable', async () => {
		mockPost.mockRejectedValue(new Error('Network error'));
		render(ResetPasswordPage);

		const pwInput = screen.getByLabelText('New password') as HTMLInputElement;
		const confirmInput = screen.getByLabelText('Confirm password') as HTMLInputElement;
		await fireEvent.input(pwInput, { target: { value: 'NewPass123' } });
		await fireEvent.input(confirmInput, { target: { value: 'NewPass123' } });
		await fireEvent.submit(screen.getByText('Reset password').closest('form')!);

		await waitFor(() => {
			expect(screen.getByText('Unable to connect to the server. Please try again.')).toBeTruthy();
		});
	});

	it('shows password requirements hint', () => {
		render(ResetPasswordPage);
		expect(screen.getByText('At least 8 characters with one letter and one digit.')).toBeTruthy();
	});

	it('redirects to login after success', async () => {
		vi.useFakeTimers();
		mockPost.mockResolvedValue(undefined);
		render(ResetPasswordPage);

		const pwInput = screen.getByLabelText('New password') as HTMLInputElement;
		const confirmInput = screen.getByLabelText('Confirm password') as HTMLInputElement;
		await fireEvent.input(pwInput, { target: { value: 'NewPass123' } });
		await fireEvent.input(confirmInput, { target: { value: 'NewPass123' } });
		await fireEvent.submit(screen.getByText('Reset password').closest('form')!);

		await waitFor(() => {
			expect(screen.getByText('Password updated')).toBeTruthy();
		});

		vi.advanceTimersByTime(3000);

		expect(goto).toHaveBeenCalledWith('/login', { replaceState: true });
		vi.useRealTimers();
	});
});
