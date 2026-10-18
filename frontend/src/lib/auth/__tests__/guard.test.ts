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

import { describe, it, expect, vi, beforeEach } from 'vitest';

vi.mock('@sveltejs/kit', () => {
	return {
		redirect: vi.fn((status: number, location: string) => {
			const err: Error & { status?: number; location?: string } = new Error('Redirect');
			err.status = status;
			err.location = location;
			throw err;
		})
	};
});

vi.mock('../service.svelte', () => {
	return {
		authService: {
			get isAuthenticated() {
				return false;
			}
		}
	};
});

import { redirect } from '@sveltejs/kit';
import { authService } from '../service.svelte';
import { sanitizeReturnUrl, getReturnUrl, requireAuth, redirectIfAuthenticated } from '../guard';

describe('sanitizeReturnUrl', () => {
	it('returns null for null input', () => {
		expect(sanitizeReturnUrl(null)).toBeNull();
	});

	it('returns null for empty string', () => {
		expect(sanitizeReturnUrl('')).toBeNull();
	});

	it('accepts a simple relative path', () => {
		expect(sanitizeReturnUrl('/dashboard')).toBe('/dashboard');
	});

	it('accepts a relative path with query parameters', () => {
		expect(sanitizeReturnUrl('/settings?tab=profile')).toBe('/settings?tab=profile');
	});

	it('accepts a nested relative path', () => {
		expect(sanitizeReturnUrl('/org/123/projects')).toBe('/org/123/projects');
	});

	it('accepts root path', () => {
		expect(sanitizeReturnUrl('/')).toBe('/');
	});

	it('rejects protocol-relative URLs starting with //', () => {
		expect(sanitizeReturnUrl('//evil.com')).toBeNull();
	});

	it('rejects protocol-relative URLs with path', () => {
		expect(sanitizeReturnUrl('//evil.com/phish')).toBeNull();
	});

	it('rejects absolute URLs with http://', () => {
		expect(sanitizeReturnUrl('http://evil.com')).toBeNull();
	});

	it('rejects absolute URLs with https://', () => {
		expect(sanitizeReturnUrl('https://evil.com/steal')).toBeNull();
	});

	it('rejects URLs with arbitrary protocol', () => {
		expect(sanitizeReturnUrl('javascript://alert(1)')).toBeNull();
	});

	it('rejects strings that do not start with /', () => {
		expect(sanitizeReturnUrl('dashboard')).toBeNull();
	});

	it('rejects relative path containing :// in the middle', () => {
		expect(sanitizeReturnUrl('/redirect?url=http://evil.com')).toBeNull();
	});
});

describe('getReturnUrl', () => {
	function fakeUrl(returnUrl: string | null) {
		return {
			searchParams: {
				get(name: string): string | null {
					if (name === 'returnUrl') return returnUrl;
					return null;
				}
			}
		};
	}

	it('returns the returnUrl when it is a valid relative path', () => {
		expect(getReturnUrl(fakeUrl('/dashboard'))).toBe('/dashboard');
	});

	it('returns / when returnUrl is missing', () => {
		expect(getReturnUrl(fakeUrl(null))).toBe('/');
	});

	it('returns / when returnUrl is empty', () => {
		expect(getReturnUrl(fakeUrl(''))).toBe('/');
	});

	it('returns / when returnUrl is an absolute URL', () => {
		expect(getReturnUrl(fakeUrl('https://evil.com'))).toBe('/');
	});

	it('returns / when returnUrl is protocol-relative', () => {
		expect(getReturnUrl(fakeUrl('//evil.com'))).toBe('/');
	});

	it('returns / when returnUrl does not start with /', () => {
		expect(getReturnUrl(fakeUrl('dashboard'))).toBe('/');
	});

	it('preserves query string on valid returnUrl', () => {
		expect(getReturnUrl(fakeUrl('/search?q=test'))).toBe('/search?q=test');
	});
});

describe('requireAuth', () => {
	beforeEach(() => {
		vi.mocked(redirect).mockClear();
	});

	it('redirects to /login with encoded returnUrl when not authenticated', () => {
		vi.spyOn(authService, 'isAuthenticated', 'get').mockReturnValue(false);

		const url = new URL('http://localhost/dashboard?tab=overview');

		expect(() => requireAuth(url)).toThrow();
		expect(redirect).toHaveBeenCalledWith(302, '/login?returnUrl=%2Fdashboard%3Ftab%3Doverview');
	});

	it('redirects to /login without returnUrl when path is sanitized to null', () => {
		vi.spyOn(authService, 'isAuthenticated', 'get').mockReturnValue(false);

		const url = new URL('http://localhost//evil.com');

		expect(() => requireAuth(url)).toThrow();
		expect(redirect).toHaveBeenCalledWith(302, '/login');
	});

	it('does not redirect when authenticated', () => {
		vi.spyOn(authService, 'isAuthenticated', 'get').mockReturnValue(true);

		const url = new URL('http://localhost/dashboard');

		requireAuth(url);
		expect(redirect).not.toHaveBeenCalled();
	});
});

describe('redirectIfAuthenticated', () => {
	beforeEach(() => {
		vi.mocked(redirect).mockClear();
	});

	it('redirects to / when authenticated', () => {
		vi.spyOn(authService, 'isAuthenticated', 'get').mockReturnValue(true);

		expect(() => redirectIfAuthenticated()).toThrow();
		expect(redirect).toHaveBeenCalledWith(302, '/');
	});

	it('does not redirect when not authenticated', () => {
		vi.spyOn(authService, 'isAuthenticated', 'get').mockReturnValue(false);

		redirectIfAuthenticated();
		expect(redirect).not.toHaveBeenCalled();
	});
});
