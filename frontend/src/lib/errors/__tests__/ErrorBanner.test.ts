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
	let _banner: import('../types.ts').ErrorBannerState | null = null;
	let _rateLimitExpiresAt: number | null = null;
	return {
		errorStore: {
			get activeBanner() {
				return _banner;
			},
			get rateLimitExpiresAt() {
				return _rateLimitExpiresAt;
			},
			set _testBanner(v: import('../types.ts').ErrorBannerState | null) {
				_banner = v;
			},
			set _testRateLimitExpiresAt(v: number | null) {
				_rateLimitExpiresAt = v;
			},
			dismissBanner: vi.fn()
		}
	};
});

import ErrorBanner from '../ErrorBanner.svelte';
import { errorStore } from '../store.svelte.ts';
import type { ErrorBannerState } from '../types.ts';

type TestableStore = typeof errorStore & {
	_testBanner: ErrorBannerState | null;
	_testRateLimitExpiresAt: number | null;
};

function setBanner(banner: ErrorBannerState | null) {
	(errorStore as TestableStore)._testBanner = banner;
}

function setRateLimitExpiresAt(v: number | null) {
	(errorStore as TestableStore)._testRateLimitExpiresAt = v;
}

afterEach(() => {
	cleanup();
	setBanner(null);
	setRateLimitExpiresAt(null);
});

describe('ErrorBanner', () => {
	it('renders nothing when no banner', () => {
		const { container } = render(ErrorBanner);
		expect(container.querySelector('.error-banner')).toBeNull();
	});

	it('renders offline banner with warning style', () => {
		setBanner({
			type: 'offline',
			message: 'You are offline. Messages will be saved as drafts.',
			dismissible: false
		});
		const { container } = render(ErrorBanner);
		const banner = container.querySelector('.error-banner');
		expect(banner).toBeTruthy();
		expect(banner!.classList.contains('banner-warning')).toBe(true);
		expect(screen.getByText('You are offline. Messages will be saved as drafts.')).toBeTruthy();
	});

	it('renders maintenance banner with info style and dismiss button', () => {
		setBanner({
			type: 'maintenance',
			message: 'Service is temporarily unavailable — please try again later.',
			dismissible: true
		});
		const { container } = render(ErrorBanner);
		expect(container.querySelector('.banner-info')).toBeTruthy();
		expect(screen.getByRole('button', { name: 'Dismiss' })).toBeTruthy();
	});

	it('calls dismissBanner on dismiss click', async () => {
		setBanner({
			type: 'maintenance',
			message: 'Maintenance',
			dismissible: true
		});
		render(ErrorBanner);
		await fireEvent.click(screen.getByRole('button', { name: 'Dismiss' }));
		expect(errorStore.dismissBanner).toHaveBeenCalled();
	});

	it('renders back-online banner with success style', () => {
		setBanner({
			type: 'back-online',
			message: 'Back online',
			dismissible: false
		});
		const { container } = render(ErrorBanner);
		expect(container.querySelector('.banner-success')).toBeTruthy();
	});

	it('does not show dismiss for non-dismissible banners', () => {
		setBanner({
			type: 'offline',
			message: 'You are offline.',
			dismissible: false
		});
		render(ErrorBanner);
		expect(screen.queryByRole('button', { name: 'Dismiss' })).toBeNull();
	});

	it('has role="alert" and aria-live', () => {
		setBanner({
			type: 'offline',
			message: 'Offline',
			dismissible: false
		});
		render(ErrorBanner);
		const alert = screen.getByRole('alert');
		expect(alert).toBeTruthy();
		expect(alert.getAttribute('aria-live')).toBe('assertive');
	});

	it('uses polite aria-live for rate-limit banner', () => {
		setBanner({
			type: 'rate-limit',
			message: 'Rate limited',
			dismissible: false
		});
		render(ErrorBanner);
		const el = screen.getByRole('status');
		expect(el.getAttribute('aria-live')).toBe('polite');
	});
});
