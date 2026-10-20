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

import { describe, it, expect, vi, beforeEach, afterEach } from 'vitest';

describe('error store', () => {
	let errorStore: typeof import('../store.svelte.ts').errorStore;

	beforeEach(async () => {
		vi.resetModules();
		vi.useFakeTimers();
		const mod = await import('../store.svelte.ts');
		errorStore = mod.errorStore;
		errorStore.clearOnLogout();
	});

	afterEach(() => {
		vi.useRealTimers();
	});

	it('starts with no active banner', () => {
		expect(errorStore.activeBanner).toBeNull();
	});

	it('starts with no rate limit', () => {
		expect(errorStore.isRateLimited).toBe(false);
		expect(errorStore.rateLimitExpiresAt).toBeNull();
	});

	it('starts with session not expired', () => {
		expect(errorStore.sessionExpired).toBe(false);
		expect(errorStore.returnUrl).toBeNull();
	});

	it('starts as online', () => {
		expect(errorStore.isOffline).toBe(false);
		expect(errorStore.isServerUnreachable).toBe(false);
	});

	describe('offline state', () => {
		it('shows offline banner when set offline (no server)', () => {
			errorStore.setOffline(false);
			expect(errorStore.isOffline).toBe(true);
			expect(errorStore.isServerUnreachable).toBe(false);
			const banner = errorStore.activeBanner;
			expect(banner).not.toBeNull();
			expect(banner!.type).toBe('offline');
			expect(banner!.dismissible).toBe(false);
		});

		it('shows server-unreachable banner when server is unreachable', () => {
			errorStore.setOffline(true);
			expect(errorStore.isOffline).toBe(true);
			expect(errorStore.isServerUnreachable).toBe(true);
			const banner = errorStore.activeBanner;
			expect(banner).not.toBeNull();
			expect(banner!.type).toBe('server-unreachable');
		});

		it('shows back-online banner on recovery then auto-dismisses', () => {
			errorStore.setOffline(false);
			errorStore.clearOffline();
			expect(errorStore.isOffline).toBe(false);
			const banner = errorStore.activeBanner;
			expect(banner).not.toBeNull();
			expect(banner!.type).toBe('back-online');

			vi.advanceTimersByTime(3000);
			expect(errorStore.activeBanner).toBeNull();
		});

		it('clearOffline is idempotent when already online', () => {
			errorStore.clearOffline();
			expect(errorStore.activeBanner).toBeNull();
		});
	});

	describe('offline priority', () => {
		it('offline banner takes priority over rate-limit', () => {
			errorStore.setRateLimit(30000);
			errorStore.setOffline(false);
			expect(errorStore.activeBanner!.type).toBe('offline');
		});

		it('offline banner takes priority over maintenance', () => {
			errorStore.showMaintenance();
			errorStore.setOffline(false);
			expect(errorStore.activeBanner!.type).toBe('offline');
		});
	});

	describe('rate limit', () => {
		it('sets rate limit with countdown', () => {
			vi.setSystemTime(new Date('2026-10-19T12:00:00Z'));
			errorStore.setRateLimit(30000);

			expect(errorStore.isRateLimited).toBe(true);
			expect(errorStore.rateLimitExpiresAt).toBe(Date.now() + 30000);
			const banner = errorStore.activeBanner;
			expect(banner).not.toBeNull();
			expect(banner!.type).toBe('rate-limit');
			expect(banner!.dismissible).toBe(false);
		});

		it('auto-clears rate limit after duration', () => {
			errorStore.setRateLimit(5000);
			expect(errorStore.isRateLimited).toBe(true);

			vi.advanceTimersByTime(5000);
			expect(errorStore.isRateLimited).toBe(false);
			expect(errorStore.activeBanner).toBeNull();
		});

		it('uses fallback 60s when retryAfterMs is null', () => {
			errorStore.setRateLimit(null);
			expect(errorStore.isRateLimited).toBe(true);

			vi.advanceTimersByTime(59999);
			expect(errorStore.isRateLimited).toBe(true);

			vi.advanceTimersByTime(1);
			expect(errorStore.isRateLimited).toBe(false);
		});

		it('clearRateLimit cancels timer and resets state', () => {
			errorStore.setRateLimit(30000);
			errorStore.clearRateLimit();

			expect(errorStore.isRateLimited).toBe(false);
			expect(errorStore.rateLimitExpiresAt).toBeNull();

			vi.advanceTimersByTime(30000);
			expect(errorStore.isRateLimited).toBe(false);
		});

		it('new setRateLimit replaces existing timer', () => {
			errorStore.setRateLimit(5000);
			errorStore.setRateLimit(10000);

			vi.advanceTimersByTime(5000);
			expect(errorStore.isRateLimited).toBe(true);

			vi.advanceTimersByTime(5000);
			expect(errorStore.isRateLimited).toBe(false);
		});

		it('rate-limit banner message contains countdown', () => {
			vi.setSystemTime(new Date('2026-10-19T12:00:00Z'));
			errorStore.setRateLimit(90000);
			const banner = errorStore.activeBanner;
			expect(banner!.message).toContain('1m 30s');
		});

		it('rate-limit banner shows countdown even with null retryAfterMs (fallback 60s)', () => {
			vi.setSystemTime(new Date('2026-10-19T12:00:00Z'));
			errorStore.setRateLimit(null);
			const banner = errorStore.activeBanner;
			expect(banner!.message).toContain('1m');
		});
	});

	describe('session expired', () => {
		it('sets session expired with return URL', () => {
			errorStore.setSessionExpired('/chat/123');
			expect(errorStore.sessionExpired).toBe(true);
			expect(errorStore.returnUrl).toBe('/chat/123');
		});
	});

	describe('maintenance banner', () => {
		it('shows maintenance banner', () => {
			errorStore.showMaintenance();
			const banner = errorStore.activeBanner;
			expect(banner).not.toBeNull();
			expect(banner!.type).toBe('maintenance');
			expect(banner!.dismissible).toBe(true);
		});

		it('dismissBanner clears maintenance', () => {
			errorStore.showMaintenance();
			errorStore.dismissBanner();
			expect(errorStore.activeBanner).toBeNull();
		});
	});

	describe('banner priority', () => {
		it('rate-limit takes priority over maintenance', () => {
			errorStore.showMaintenance();
			errorStore.setRateLimit(10000);
			expect(errorStore.activeBanner!.type).toBe('rate-limit');
		});

		it('back-online takes priority over rate-limit', () => {
			errorStore.setRateLimit(10000);
			errorStore.setOffline(false);
			errorStore.clearOffline();
			expect(errorStore.activeBanner!.type).toBe('back-online');
		});
	});

	describe('clearOnLogout', () => {
		it('resets all state', () => {
			errorStore.setOffline(true);
			errorStore.setRateLimit(30000);
			errorStore.setSessionExpired('/settings');
			errorStore.showMaintenance();

			errorStore.clearOnLogout();

			expect(errorStore.isOffline).toBe(false);
			expect(errorStore.isServerUnreachable).toBe(false);
			expect(errorStore.isRateLimited).toBe(false);
			expect(errorStore.rateLimitExpiresAt).toBeNull();
			expect(errorStore.sessionExpired).toBe(false);
			expect(errorStore.returnUrl).toBeNull();
			expect(errorStore.activeBanner).toBeNull();
		});

		it('cancels pending timers', () => {
			errorStore.setRateLimit(30000);
			errorStore.setOffline(false);
			errorStore.clearOffline();

			errorStore.clearOnLogout();

			vi.advanceTimersByTime(30000);
			expect(errorStore.isRateLimited).toBe(false);
			expect(errorStore.activeBanner).toBeNull();
		});
	});
});
