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

vi.mock('../store.svelte.ts', () => {
	let _expired = false;
	let _returnUrl: string | null = null;
	return {
		errorStore: {
			get sessionExpired() {
				return _expired;
			},
			get returnUrl() {
				return _returnUrl;
			},
			set _testSessionExpired(v: boolean) {
				_expired = v;
			},
			set _testReturnUrl(v: string | null) {
				_returnUrl = v;
			}
		}
	};
});

import SessionExpiredModal from '../SessionExpiredModal.svelte';
import { errorStore } from '../store.svelte.ts';

type TestableStore = typeof errorStore & {
	_testSessionExpired: boolean;
	_testReturnUrl: string | null;
};

function setExpired(expired: boolean, returnUrl: string | null = null) {
	(errorStore as TestableStore)._testSessionExpired = expired;
	(errorStore as TestableStore)._testReturnUrl = returnUrl;
}

afterEach(() => {
	cleanup();
	setExpired(false);
});

describe('SessionExpiredModal', () => {
	it('renders nothing when session is not expired', () => {
		const { container } = render(SessionExpiredModal);
		expect(container.querySelector('.session-modal')).toBeNull();
	});

	it('renders modal when session is expired', () => {
		setExpired(true, '/chat/123');
		render(SessionExpiredModal);
		expect(screen.getByRole('alertdialog')).toBeTruthy();
		expect(screen.getByText('Session expired')).toBeTruthy();
		expect(screen.getByText('Your session has expired — please sign in again.')).toBeTruthy();
	});

	it('has sign in button', () => {
		setExpired(true);
		render(SessionExpiredModal);
		expect(screen.getByRole('button', { name: 'Sign in' })).toBeTruthy();
	});

	it('has aria-modal attribute', () => {
		setExpired(true);
		render(SessionExpiredModal);
		const dialog = screen.getByRole('alertdialog');
		expect(dialog.getAttribute('aria-modal')).toBe('true');
	});

	it('prevents Escape key from closing', async () => {
		setExpired(true);
		render(SessionExpiredModal);
		const dialog = screen.getByRole('alertdialog');
		await fireEvent.keyDown(dialog, { key: 'Escape' });
		expect(screen.getByRole('alertdialog')).toBeTruthy();
	});

	it('navigates to login with returnUrl on sign in', async () => {
		setExpired(true, '/settings');
		render(SessionExpiredModal);

		const hrefSetter = vi.fn();
		Object.defineProperty(window, 'location', {
			value: new Proxy(window.location, {
				set(_target, prop, value) {
					if (prop === 'href') hrefSetter(value);
					return true;
				}
			}),
			writable: true,
			configurable: true
		});

		await fireEvent.click(screen.getByRole('button', { name: 'Sign in' }));
		expect(hrefSetter).toHaveBeenCalledWith('/login?returnUrl=%2Fsettings');
	});

	it('uses "/" as default returnUrl when null', async () => {
		setExpired(true, null);
		render(SessionExpiredModal);

		const hrefSetter = vi.fn();
		Object.defineProperty(window, 'location', {
			value: new Proxy(window.location, {
				set(_target, prop, value) {
					if (prop === 'href') hrefSetter(value);
					return true;
				}
			}),
			writable: true,
			configurable: true
		});

		await fireEvent.click(screen.getByRole('button', { name: 'Sign in' }));
		expect(hrefSetter).toHaveBeenCalledWith('/login?returnUrl=%2F');
	});
});
