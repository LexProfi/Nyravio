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
import { render, screen, cleanup, waitFor, fireEvent } from '@testing-library/svelte';

vi.mock('#lib/auth/service.svelte.ts', () => ({
	authService: {
		login: vi.fn(),
		verifyMfa: vi.fn(),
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

vi.mock('#lib/api/client.ts', () => ({
	api: {
		get: vi.fn().mockResolvedValue({ setupRequired: false })
	}
}));

vi.mock('#lib/auth/guard.ts', () => ({
	getReturnUrl: vi.fn().mockReturnValue('/')
}));

vi.mock('$app/navigation', () => ({
	goto: vi.fn()
}));

vi.mock('$app/state', () => ({
	page: { url: new URL('http://localhost/login') }
}));

vi.mock('#lib/theme/store.svelte.ts', () => ({
	themeStore: {
		preference: 'system',
		resolved: 'light',
		setTheme: vi.fn()
	}
}));

vi.mock('svelte-sonner', () => ({
	toast: { success: vi.fn(), error: vi.fn(), info: vi.fn() }
}));

import { authService } from '#lib/auth/service.svelte.ts';
import { goto } from '$app/navigation';
import { HttpError } from '#lib/api/types.ts';
import type { MfaChallengeResponse, LoginResponse } from '#lib/api/types.ts';
import LoginPage from '../../../routes/(auth)/login/+page.svelte';

const MFA_CHALLENGE: MfaChallengeResponse = {
	mfaRequired: true,
	mfaPendingToken: 'pending-token-123',
	pendingTokenExpiresIn: 300
};

const LOGIN_SUCCESS: LoginResponse = {
	accessToken: 'access-123',
	refreshToken: 'refresh-123',
	expiresIn: 3600,
	userId: 'u1',
	displayName: 'Test User',
	role: 'USER'
};

afterEach(() => {
	cleanup();
	vi.clearAllMocks();
});

describe('MFA Login Flow', () => {
	it('shows login form by default', async () => {
		render(LoginPage);
		expect(screen.getByText('Sign in to your workspace')).toBeTruthy();
		expect(screen.getByLabelText('Email')).toBeTruthy();
		expect(screen.getByLabelText('Password')).toBeTruthy();
	});

	it('transitions to MFA step when login returns challenge', async () => {
		vi.mocked(authService.login).mockResolvedValue(MFA_CHALLENGE);
		render(LoginPage);

		const emailInput = screen.getByLabelText('Email') as HTMLInputElement;
		const passwordInput = screen.getByLabelText('Password') as HTMLInputElement;
		await fireEvent.input(emailInput, { target: { value: 'user@example.com' } });
		await fireEvent.input(passwordInput, { target: { value: 'password123' } });
		await fireEvent.click(screen.getByText('Sign in').closest('button')!);

		await waitFor(() => {
			expect(screen.getByText('Two-factor authentication')).toBeTruthy();
		});
		expect(screen.getByText('Enter the code from your authenticator app')).toBeTruthy();
	});

	it('shows TOTP input field in MFA step', async () => {
		vi.mocked(authService.login).mockResolvedValue(MFA_CHALLENGE);
		render(LoginPage);

		await fireEvent.input(screen.getByLabelText('Email'), {
			target: { value: 'user@example.com' }
		});
		await fireEvent.input(screen.getByLabelText('Password'), {
			target: { value: 'password123' }
		});
		await fireEvent.click(screen.getByText('Sign in').closest('button')!);

		await waitFor(() => {
			expect(screen.getByText('Two-factor authentication')).toBeTruthy();
		});

		const totpInput = document.getElementById('totp-code') as HTMLInputElement;
		expect(totpInput).toBeTruthy();
		expect(totpInput.getAttribute('inputmode')).toBe('numeric');
		expect(totpInput.getAttribute('autocomplete')).toBe('one-time-code');
		expect(totpInput.getAttribute('maxlength')).toBe('6');
	});

	it('verify button disabled until 6 digits entered', async () => {
		vi.mocked(authService.login).mockResolvedValue(MFA_CHALLENGE);
		render(LoginPage);

		await fireEvent.input(screen.getByLabelText('Email'), {
			target: { value: 'user@example.com' }
		});
		await fireEvent.input(screen.getByLabelText('Password'), {
			target: { value: 'password123' }
		});
		await fireEvent.click(screen.getByText('Sign in').closest('button')!);

		await waitFor(() => {
			expect(screen.getByText('Two-factor authentication')).toBeTruthy();
		});

		const verifyBtn = screen.getByText('Verify').closest('button')!;
		expect(verifyBtn.disabled).toBe(true);

		const totpInput = document.getElementById('totp-code') as HTMLInputElement;
		await fireEvent.input(totpInput, { target: { value: '123456' } });
		expect(verifyBtn.disabled).toBe(false);
	});

	it('calls verifyMfa with TOTP code and redirects on success', async () => {
		vi.mocked(authService.login).mockResolvedValue(MFA_CHALLENGE);
		vi.mocked(authService.verifyMfa).mockResolvedValue(LOGIN_SUCCESS);
		render(LoginPage);

		await fireEvent.input(screen.getByLabelText('Email'), {
			target: { value: 'user@example.com' }
		});
		await fireEvent.input(screen.getByLabelText('Password'), {
			target: { value: 'password123' }
		});
		await fireEvent.click(screen.getByText('Sign in').closest('button')!);

		await waitFor(() => {
			expect(screen.getByText('Two-factor authentication')).toBeTruthy();
		});

		const totpInput = document.getElementById('totp-code') as HTMLInputElement;
		await fireEvent.input(totpInput, { target: { value: '123456' } });
		await fireEvent.click(screen.getByText('Verify').closest('button')!);

		await waitFor(() => {
			expect(authService.verifyMfa).toHaveBeenCalledWith(
				'pending-token-123',
				'123456',
				undefined,
				undefined
			);
		});
		expect(goto).toHaveBeenCalledWith('/', { replaceState: true });
	});

	it('shows error on invalid TOTP code', async () => {
		vi.mocked(authService.login).mockResolvedValue(MFA_CHALLENGE);
		vi.mocked(authService.verifyMfa).mockRejectedValue(
			new HttpError(401, { status: 401, message: 'Invalid TOTP code' })
		);
		render(LoginPage);

		await fireEvent.input(screen.getByLabelText('Email'), {
			target: { value: 'user@example.com' }
		});
		await fireEvent.input(screen.getByLabelText('Password'), {
			target: { value: 'password123' }
		});
		await fireEvent.click(screen.getByText('Sign in').closest('button')!);

		await waitFor(() => {
			expect(screen.getByText('Two-factor authentication')).toBeTruthy();
		});

		const totpInput = document.getElementById('totp-code') as HTMLInputElement;
		await fireEvent.input(totpInput, { target: { value: '999999' } });
		await fireEvent.click(screen.getByText('Verify').closest('button')!);

		await waitFor(() => {
			expect(screen.getByText('Invalid code. Please try again.')).toBeTruthy();
		});
	});

	it('toggles to recovery code mode', async () => {
		vi.mocked(authService.login).mockResolvedValue(MFA_CHALLENGE);
		render(LoginPage);

		await fireEvent.input(screen.getByLabelText('Email'), {
			target: { value: 'user@example.com' }
		});
		await fireEvent.input(screen.getByLabelText('Password'), {
			target: { value: 'password123' }
		});
		await fireEvent.click(screen.getByText('Sign in').closest('button')!);

		await waitFor(() => {
			expect(screen.getByText('Two-factor authentication')).toBeTruthy();
		});

		await fireEvent.click(screen.getByText('Use a recovery code'));

		expect(screen.getByText('Enter one of your recovery codes')).toBeTruthy();
		expect(screen.getByLabelText('Recovery code')).toBeTruthy();
	});

	it('calls verifyMfa with recovery code', async () => {
		vi.mocked(authService.login).mockResolvedValue(MFA_CHALLENGE);
		vi.mocked(authService.verifyMfa).mockResolvedValue(LOGIN_SUCCESS);
		render(LoginPage);

		await fireEvent.input(screen.getByLabelText('Email'), {
			target: { value: 'user@example.com' }
		});
		await fireEvent.input(screen.getByLabelText('Password'), {
			target: { value: 'password123' }
		});
		await fireEvent.click(screen.getByText('Sign in').closest('button')!);

		await waitFor(() => {
			expect(screen.getByText('Two-factor authentication')).toBeTruthy();
		});

		await fireEvent.click(screen.getByText('Use a recovery code'));
		const recoveryInput = screen.getByLabelText('Recovery code') as HTMLInputElement;
		await fireEvent.input(recoveryInput, { target: { value: 'ABCDE-12345' } });
		await fireEvent.click(screen.getByText('Verify').closest('button')!);

		await waitFor(() => {
			expect(authService.verifyMfa).toHaveBeenCalledWith(
				'pending-token-123',
				undefined,
				'ABCDE-12345',
				undefined
			);
		});
	});

	it('toggles back to authenticator mode', async () => {
		vi.mocked(authService.login).mockResolvedValue(MFA_CHALLENGE);
		render(LoginPage);

		await fireEvent.input(screen.getByLabelText('Email'), {
			target: { value: 'user@example.com' }
		});
		await fireEvent.input(screen.getByLabelText('Password'), {
			target: { value: 'password123' }
		});
		await fireEvent.click(screen.getByText('Sign in').closest('button')!);

		await waitFor(() => {
			expect(screen.getByText('Two-factor authentication')).toBeTruthy();
		});

		await fireEvent.click(screen.getByText('Use a recovery code'));
		expect(screen.getByLabelText('Recovery code')).toBeTruthy();

		await fireEvent.click(screen.getByText('Use authenticator code'));
		expect(document.getElementById('totp-code')).toBeTruthy();
	});

	it('"Back to sign in" returns to login form', async () => {
		vi.mocked(authService.login).mockResolvedValue(MFA_CHALLENGE);
		render(LoginPage);

		await fireEvent.input(screen.getByLabelText('Email'), {
			target: { value: 'user@example.com' }
		});
		await fireEvent.input(screen.getByLabelText('Password'), {
			target: { value: 'password123' }
		});
		await fireEvent.click(screen.getByText('Sign in').closest('button')!);

		await waitFor(() => {
			expect(screen.getByText('Two-factor authentication')).toBeTruthy();
		});

		await fireEvent.click(screen.getByText('Back to sign in'));

		expect(screen.getByText('Sign in to your workspace')).toBeTruthy();
		expect(screen.getByLabelText('Email')).toBeTruthy();
	});

	it('trust device checkbox is present', async () => {
		vi.mocked(authService.login).mockResolvedValue(MFA_CHALLENGE);
		render(LoginPage);

		await fireEvent.input(screen.getByLabelText('Email'), {
			target: { value: 'user@example.com' }
		});
		await fireEvent.input(screen.getByLabelText('Password'), {
			target: { value: 'password123' }
		});
		await fireEvent.click(screen.getByText('Sign in').closest('button')!);

		await waitFor(() => {
			expect(screen.getByText('Two-factor authentication')).toBeTruthy();
		});

		expect(screen.getByText('Remember this device for 30 days')).toBeTruthy();
	});

	it('sends trustDevice=true when checkbox checked', async () => {
		vi.mocked(authService.login).mockResolvedValue(MFA_CHALLENGE);
		vi.mocked(authService.verifyMfa).mockResolvedValue(LOGIN_SUCCESS);
		render(LoginPage);

		await fireEvent.input(screen.getByLabelText('Email'), {
			target: { value: 'user@example.com' }
		});
		await fireEvent.input(screen.getByLabelText('Password'), {
			target: { value: 'password123' }
		});
		await fireEvent.click(screen.getByText('Sign in').closest('button')!);

		await waitFor(() => {
			expect(screen.getByText('Two-factor authentication')).toBeTruthy();
		});

		const checkbox = document.querySelector('.trust-device-checkbox') as HTMLInputElement;
		await fireEvent.click(checkbox);

		const totpInput = document.getElementById('totp-code') as HTMLInputElement;
		await fireEvent.input(totpInput, { target: { value: '123456' } });
		await fireEvent.click(screen.getByText('Verify').closest('button')!);

		await waitFor(() => {
			expect(authService.verifyMfa).toHaveBeenCalledWith(
				'pending-token-123',
				'123456',
				undefined,
				true
			);
		});
	});

	it('TOTP input strips non-digits', async () => {
		vi.mocked(authService.login).mockResolvedValue(MFA_CHALLENGE);
		render(LoginPage);

		await fireEvent.input(screen.getByLabelText('Email'), {
			target: { value: 'user@example.com' }
		});
		await fireEvent.input(screen.getByLabelText('Password'), {
			target: { value: 'password123' }
		});
		await fireEvent.click(screen.getByText('Sign in').closest('button')!);

		await waitFor(() => {
			expect(screen.getByText('Two-factor authentication')).toBeTruthy();
		});

		const totpInput = document.getElementById('totp-code') as HTMLInputElement;
		await fireEvent.input(totpInput, { target: { value: '12ab34cd56' } });
		expect(totpInput.value).toBe('123456');
	});

	it('shows network error in MFA step', async () => {
		vi.mocked(authService.login).mockResolvedValue(MFA_CHALLENGE);
		vi.mocked(authService.verifyMfa).mockRejectedValue(new Error('Network failure'));
		render(LoginPage);

		await fireEvent.input(screen.getByLabelText('Email'), {
			target: { value: 'user@example.com' }
		});
		await fireEvent.input(screen.getByLabelText('Password'), {
			target: { value: 'password123' }
		});
		await fireEvent.click(screen.getByText('Sign in').closest('button')!);

		await waitFor(() => {
			expect(screen.getByText('Two-factor authentication')).toBeTruthy();
		});

		const totpInput = document.getElementById('totp-code') as HTMLInputElement;
		await fireEvent.input(totpInput, { target: { value: '123456' } });
		await fireEvent.click(screen.getByText('Verify').closest('button')!);

		await waitFor(() => {
			expect(screen.getByText('Unable to connect to the server. Please try again.')).toBeTruthy();
		});
	});
});
