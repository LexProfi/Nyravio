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
