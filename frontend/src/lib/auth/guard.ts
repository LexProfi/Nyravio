// Copyright 2026 Aleksandr Listopad
// SPDX-License-Identifier: Apache-2.0

import { redirect } from '@sveltejs/kit';
import { authService } from './service.svelte';

export function requireAuth(url: URL): void {
	if (!authService.isAuthenticated) {
		const returnUrl = sanitizeReturnUrl(url.pathname + url.search);
		redirect(302, `/login${returnUrl ? `?returnUrl=${encodeURIComponent(returnUrl)}` : ''}`);
	}
}

export function redirectIfAuthenticated(): void {
	if (authService.isAuthenticated) {
		redirect(302, '/');
	}
}

export function sanitizeReturnUrl(raw: string | null): string | null {
	if (!raw) return null;
	if (raw.startsWith('//') || raw.includes('://')) return null;
	if (!raw.startsWith('/')) return null;
	return raw;
}

export function getReturnUrl(url: { searchParams: { get(name: string): string | null } }): string {
	const raw = url.searchParams.get('returnUrl');
	return sanitizeReturnUrl(raw) ?? '/';
}
