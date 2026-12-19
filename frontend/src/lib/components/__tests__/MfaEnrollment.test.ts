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
import { render, screen, cleanup, waitFor, fireEvent } from '@testing-library/svelte';

vi.mock('#lib/api/client.ts', () => ({
	api: {
		get: vi.fn(),
		post: vi.fn(),
		delete: vi.fn()
	}
}));

vi.mock('#lib/auth/service.svelte.ts', () => ({
	authService: {}
}));

vi.mock('svelte-sonner', () => ({
	toast: { success: vi.fn(), error: vi.fn() }
}));

vi.mock('qrcode', () => ({
	default: {
		toDataURL: vi.fn().mockResolvedValue('data:image/png;base64,mockqr')
	}
}));

vi.mock('#lib/stores/reducedMotion.svelte.ts', () => ({
	reducedMotionStore: { active: true }
}));

vi.mock('#lib/stores/displaySettings.svelte.ts', () => ({
	displaySettingsStore: { timestampFormat: 'relative' }
}));

vi.mock('#lib/utils/time.ts', () => ({
	formatTimestamp: vi.fn().mockReturnValue('2 hours ago')
}));

import { api } from '#lib/api/client.ts';
import { toast } from 'svelte-sonner';
import { HttpError } from '#lib/api/types.ts';
import { errorStore } from '#lib/errors/store.svelte.ts';
import MfaEnrollment from '../MfaEnrollment.svelte';

afterEach(() => {
	cleanup();
	errorStore.clearOnLogout();
	vi.clearAllMocks();
});

describe('MfaEnrollment — disabled state', () => {
	it('shows "Disabled" badge when MFA not enabled', () => {
		vi.mocked(api.get).mockResolvedValue([]);
		render(MfaEnrollment, { props: { mfaEnabled: false } });
		expect(screen.getByText('Disabled')).toBeTruthy();
	});

	it('shows "Set up" button when MFA not enabled', () => {
		vi.mocked(api.get).mockResolvedValue([]);
		render(MfaEnrollment, { props: { mfaEnabled: false } });
		expect(screen.getByText('Set up')).toBeTruthy();
	});

	it('does not show "Regenerate recovery codes" when disabled', () => {
		vi.mocked(api.get).mockResolvedValue([]);
		render(MfaEnrollment, { props: { mfaEnabled: false } });
		expect(screen.queryByText('Regenerate recovery codes')).toBeNull();
	});
});

describe('MfaEnrollment — enabled state', () => {
	it('shows "Enabled" badge when MFA enabled', () => {
		vi.mocked(api.get).mockResolvedValue([]);
		render(MfaEnrollment, { props: { mfaEnabled: true } });
		expect(screen.getByText('Enabled')).toBeTruthy();
	});

	it('does not show "Set up" button when MFA enabled', () => {
		vi.mocked(api.get).mockResolvedValue([]);
		render(MfaEnrollment, { props: { mfaEnabled: true } });
		expect(screen.queryByText('Set up')).toBeNull();
	});

	it('shows "Regenerate recovery codes" button when enabled', () => {
		vi.mocked(api.get).mockResolvedValue([]);
		render(MfaEnrollment, { props: { mfaEnabled: true } });
		expect(screen.getByText('Regenerate recovery codes')).toBeTruthy();
	});

	it('shows trusted devices section when enabled', () => {
		vi.mocked(api.get).mockResolvedValue([]);
		render(MfaEnrollment, { props: { mfaEnabled: true } });
		expect(screen.getByText('Trusted devices')).toBeTruthy();
	});
});

describe('MfaEnrollment — enrollment flow', () => {
	it('starts enrollment and shows QR code', async () => {
		vi.mocked(api.get).mockResolvedValue([]);
		vi.mocked(api.post).mockResolvedValue({
			secret: 'JBSWY3DPEHPK3PXP',
			otpAuthUri: 'otpauth://totp/Nyravio:user@example.com?secret=JBSWY3DPEHPK3PXP'
		});
		render(MfaEnrollment, { props: { mfaEnabled: false } });

		await fireEvent.click(screen.getByText('Set up'));

		await waitFor(() => {
			expect(screen.getByText('Set up your authenticator')).toBeTruthy();
		});
		expect(screen.getByAltText('TOTP QR code')).toBeTruthy();
		expect(screen.getByText('JBSWY3DPEHPK3PXP')).toBeTruthy();
	});

	it('shows error toast when enrollment fails', async () => {
		vi.mocked(api.get).mockResolvedValue([]);
		vi.mocked(api.post).mockRejectedValue(
			new HttpError(500, { status: 500, message: 'Server error' })
		);
		render(MfaEnrollment, { props: { mfaEnabled: false } });

		await fireEvent.click(screen.getByText('Set up'));

		await waitFor(() => {
			expect(toast.error).toHaveBeenCalledWith('Server error');
		});
	});

	it('verifies enrollment code and shows recovery codes', async () => {
		vi.mocked(api.get).mockResolvedValue([]);
		vi.mocked(api.post)
			.mockResolvedValueOnce({
				secret: 'TESTSECRET',
				otpAuthUri: 'otpauth://totp/Test'
			})
			.mockResolvedValueOnce({
				recoveryCodes: [
					'AAAAA-BBBBB',
					'CCCCC-DDDDD',
					'EEEEE-FFFFF',
					'GGGGG-HHHHH',
					'IIIII-JJJJJ',
					'KKKKK-LLLLL',
					'MMMMM-NNNNN',
					'OOOOO-PPPPP'
				]
			});

		const onMfaChange = vi.fn();
		render(MfaEnrollment, { props: { mfaEnabled: false, onMfaChange } });

		await fireEvent.click(screen.getByText('Set up'));
		await waitFor(() => {
			expect(screen.getByText('Set up your authenticator')).toBeTruthy();
		});

		const codeInput = document.getElementById('mfa-verify-code') as HTMLInputElement;
		await fireEvent.input(codeInput, { target: { value: '123456' } });
		await fireEvent.click(screen.getByText('Verify and enable').closest('button')!);

		await waitFor(() => {
			expect(screen.getByText('Save your recovery codes')).toBeTruthy();
		});
		expect(screen.getByText('AAAAA-BBBBB')).toBeTruthy();
		expect(screen.getByText('OOOOO-PPPPP')).toBeTruthy();
		expect(onMfaChange).toHaveBeenCalled();
		errorStore.setSessionExpired('/account');
		await waitFor(() => expect(errorStore.sessionExpired).toBe(false));
		expect(screen.getByText('Save your recovery codes')).toBeTruthy();
	});

	it('shows verification error for invalid code', async () => {
		vi.mocked(api.get).mockResolvedValue([]);
		vi.mocked(api.post)
			.mockResolvedValueOnce({
				secret: 'TESTSECRET',
				otpAuthUri: 'otpauth://totp/Test'
			})
			.mockRejectedValueOnce(new HttpError(400, { status: 400, message: 'Invalid code' }));

		render(MfaEnrollment, { props: { mfaEnabled: false } });

		await fireEvent.click(screen.getByText('Set up'));
		await waitFor(() => {
			expect(screen.getByText('Set up your authenticator')).toBeTruthy();
		});

		const codeInput = document.getElementById('mfa-verify-code') as HTMLInputElement;
		await fireEvent.input(codeInput, { target: { value: '000000' } });
		await fireEvent.click(screen.getByText('Verify and enable').closest('button')!);

		await waitFor(() => {
			expect(
				screen.getByText('Invalid code. Check your authenticator app and try again.')
			).toBeTruthy();
		});
	});

	it('cancel returns to idle state', async () => {
		vi.mocked(api.get).mockResolvedValue([]);
		vi.mocked(api.post).mockResolvedValue({
			secret: 'TESTSECRET',
			otpAuthUri: 'otpauth://totp/Test'
		});
		render(MfaEnrollment, { props: { mfaEnabled: false } });

		await fireEvent.click(screen.getByText('Set up'));
		await waitFor(() => {
			expect(screen.getByText('Set up your authenticator')).toBeTruthy();
		});

		await fireEvent.click(screen.getByText('Cancel').closest('button')!);
		expect(screen.getByText('Set up')).toBeTruthy();
		expect(screen.getByText('Disabled')).toBeTruthy();
	});

	it('verify button disabled until 6 digits', async () => {
		vi.mocked(api.get).mockResolvedValue([]);
		vi.mocked(api.post).mockResolvedValue({
			secret: 'TESTSECRET',
			otpAuthUri: 'otpauth://totp/Test'
		});
		render(MfaEnrollment, { props: { mfaEnabled: false } });

		await fireEvent.click(screen.getByText('Set up'));
		await waitFor(() => {
			expect(screen.getByText('Set up your authenticator')).toBeTruthy();
		});

		const verifyBtn = screen.getByText('Verify and enable').closest('button')!;
		expect(verifyBtn.disabled).toBe(true);

		const codeInput = document.getElementById('mfa-verify-code') as HTMLInputElement;
		await fireEvent.input(codeInput, { target: { value: '12345' } });
		expect(verifyBtn.disabled).toBe(true);

		await fireEvent.input(codeInput, { target: { value: '123456' } });
		expect(verifyBtn.disabled).toBe(false);
	});
});

describe('MfaEnrollment — recovery codes display', () => {
	it('"Done" button disabled until codes confirmed', async () => {
		vi.mocked(api.get).mockResolvedValue([]);
		vi.mocked(api.post)
			.mockResolvedValueOnce({ secret: 'S', otpAuthUri: 'otpauth://test' })
			.mockResolvedValueOnce({
				recoveryCodes: ['CODE1', 'CODE2', 'CODE3', 'CODE4', 'CODE5', 'CODE6', 'CODE7', 'CODE8']
			});

		render(MfaEnrollment, { props: { mfaEnabled: false } });
		await fireEvent.click(screen.getByText('Set up'));
		await waitFor(() => expect(screen.getByText('Set up your authenticator')).toBeTruthy());

		const codeInput = document.getElementById('mfa-verify-code') as HTMLInputElement;
		await fireEvent.input(codeInput, { target: { value: '123456' } });
		await fireEvent.click(screen.getByText('Verify and enable').closest('button')!);

		await waitFor(() => expect(screen.getByText('Save your recovery codes')).toBeTruthy());

		const doneBtn = screen.getByText('Done').closest('button')!;
		expect(doneBtn.disabled).toBe(true);

		const checkbox = document.querySelector('.codes-confirm-checkbox') as HTMLInputElement;
		await fireEvent.click(checkbox);
		expect(doneBtn.disabled).toBe(false);
	});

	it('shows copy and download buttons', async () => {
		vi.mocked(api.get).mockResolvedValue([]);
		vi.mocked(api.post)
			.mockResolvedValueOnce({ secret: 'S', otpAuthUri: 'otpauth://test' })
			.mockResolvedValueOnce({ recoveryCodes: ['C1', 'C2', 'C3', 'C4', 'C5', 'C6', 'C7', 'C8'] });

		render(MfaEnrollment, { props: { mfaEnabled: false } });
		await fireEvent.click(screen.getByText('Set up'));
		await waitFor(() => expect(screen.getByText('Set up your authenticator')).toBeTruthy());

		const codeInput = document.getElementById('mfa-verify-code') as HTMLInputElement;
		await fireEvent.input(codeInput, { target: { value: '123456' } });
		await fireEvent.click(screen.getByText('Verify and enable').closest('button')!);

		await waitFor(() => expect(screen.getByText('Save your recovery codes')).toBeTruthy());

		expect(screen.getByText('Copy all')).toBeTruthy();
		expect(screen.getByText('Download')).toBeTruthy();
	});
});

describe('MfaEnrollment — regenerate codes', () => {
	it('shows confirmation dialog before regenerating', async () => {
		vi.mocked(api.get).mockResolvedValue([]);
		render(MfaEnrollment, { props: { mfaEnabled: true } });

		await fireEvent.click(screen.getByText('Regenerate recovery codes'));

		await waitFor(() => {
			expect(
				screen.getByText('Regenerate recovery codes', { selector: '[class*="confirm"]' }) ||
					screen.getByText(
						'This will invalidate all your existing recovery codes and generate new ones. Make sure to save the new codes.'
					)
			).toBeTruthy();
		});
	});
});

describe('MfaEnrollment — trusted devices', () => {
	it('loads and displays trusted devices', async () => {
		vi.mocked(api.get).mockResolvedValue([
			{
				id: 'd1',
				deviceName: 'Chrome',
				userAgent: 'Mozilla/5.0 Chrome/120',
				ipAddress: '192.168.1.1',
				createdAt: '2026-10-01T00:00:00Z',
				lastUsedAt: '2026-10-31T00:00:00Z',
				expiresAt: '2026-11-30T00:00:00Z'
			}
		]);
		render(MfaEnrollment, { props: { mfaEnabled: true } });

		await waitFor(() => {
			expect(screen.getByText('Chrome')).toBeTruthy();
		});
		expect(screen.getByText(/192\.168\.1\.1/)).toBeTruthy();
	});

	it('shows empty state when no devices', async () => {
		vi.mocked(api.get).mockResolvedValue([]);
		render(MfaEnrollment, { props: { mfaEnabled: true } });

		await waitFor(() => {
			expect(screen.getByText('No trusted devices.')).toBeTruthy();
		});
	});

	it('removes a trusted device', async () => {
		vi.mocked(api.get).mockResolvedValue([
			{
				id: 'd1',
				deviceName: 'Chrome',
				userAgent: 'Chrome',
				ipAddress: '1.2.3.4',
				createdAt: '2026-10-01T00:00:00Z',
				lastUsedAt: '2026-10-31T00:00:00Z',
				expiresAt: '2026-11-30T00:00:00Z'
			}
		]);
		vi.mocked(api.delete).mockResolvedValue(undefined);
		render(MfaEnrollment, { props: { mfaEnabled: true } });

		await waitFor(() => {
			expect(screen.getByText('Chrome')).toBeTruthy();
		});

		await fireEvent.click(screen.getByText('Remove').closest('button')!);

		await waitFor(() => {
			expect(api.delete).toHaveBeenCalledWith('/api/user/trusted-devices/d1');
		});
		expect(toast.success).toHaveBeenCalledWith('Device removed');
	});

	it('does not load devices when MFA disabled', () => {
		vi.mocked(api.get).mockResolvedValue([]);
		render(MfaEnrollment, { props: { mfaEnabled: false } });
		expect(screen.queryByText('Trusted devices')).toBeNull();
	});
});
