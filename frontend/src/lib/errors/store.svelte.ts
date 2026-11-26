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

import type { ErrorBannerState } from './types.ts';
import { registerSessionStore } from '#lib/session/registry.ts';

const BACK_ONLINE_DURATION = 3000;
const FALLBACK_RATE_LIMIT_MS = 60000;

let isOffline = $state(false);
let isServerUnreachable = $state(false);
let isRateLimited = $state(false);
let rateLimitExpiresAt: number | null = $state(null);
let sessionExpired = $state(false);
let returnUrl: string | null = $state(null);
let maintenanceBanner = $state(false);
let backOnlineBanner = $state(false);

let rateLimitTimerId: ReturnType<typeof setTimeout> | null = null;
let backOnlineTimerId: ReturnType<typeof setTimeout> | null = null;

function computeActiveBanner(): ErrorBannerState | null {
	if (isOffline && !isServerUnreachable) {
		return {
			type: 'offline',
			message: 'You are offline. Messages will be saved as drafts.',
			dismissible: false
		};
	}

	if (isServerUnreachable) {
		return {
			type: 'server-unreachable',
			message: 'Connection to the server lost. Retrying...',
			dismissible: false
		};
	}

	if (backOnlineBanner) {
		return {
			type: 'back-online',
			message: 'Back online',
			dismissible: false
		};
	}

	if (isRateLimited) {
		const remaining = rateLimitExpiresAt ? Math.max(0, rateLimitExpiresAt - Date.now()) : null;
		const message =
			remaining !== null && remaining > 0
				? `You have reached the usage limit. Try again in ${formatCountdown(remaining)}.`
				: 'You have reached the usage limit. Please wait before trying again.';
		return {
			type: 'rate-limit',
			message,
			dismissible: false,
			retryAfterMs: remaining ?? undefined
		};
	}

	if (maintenanceBanner) {
		return {
			type: 'maintenance',
			message: 'Service is temporarily unavailable — please try again later.',
			dismissible: true
		};
	}

	return null;
}

function formatCountdown(ms: number): string {
	const totalSeconds = Math.ceil(ms / 1000);
	if (totalSeconds < 60) return `${totalSeconds}s`;
	const minutes = Math.floor(totalSeconds / 60);
	const seconds = totalSeconds % 60;
	return seconds > 0 ? `${minutes}m ${seconds}s` : `${minutes}m`;
}

function setRateLimit(retryAfterMs: number | null): void {
	clearRateLimitTimer();
	isRateLimited = true;
	const effectiveMs = Math.max(1000, retryAfterMs ?? FALLBACK_RATE_LIMIT_MS);
	rateLimitExpiresAt = Date.now() + effectiveMs;
	rateLimitTimerId = setTimeout(() => {
		clearRateLimit();
	}, effectiveMs);
}

function clearRateLimit(): void {
	clearRateLimitTimer();
	isRateLimited = false;
	rateLimitExpiresAt = null;
}

function clearRateLimitTimer(): void {
	if (rateLimitTimerId !== null) {
		clearTimeout(rateLimitTimerId);
		rateLimitTimerId = null;
	}
}

function setSessionExpired(url: string): void {
	sessionExpired = true;
	returnUrl = url;
}

function dismissSessionExpired(): void {
	sessionExpired = false;
	returnUrl = null;
}

function setOffline(serverUnreachable: boolean): void {
	clearBackOnlineTimer();
	backOnlineBanner = false;
	isOffline = true;
	isServerUnreachable = serverUnreachable;
}

function clearOffline(): void {
	if (!isOffline && !isServerUnreachable) return;
	isOffline = false;
	isServerUnreachable = false;
	backOnlineBanner = true;
	clearBackOnlineTimer();
	backOnlineTimerId = setTimeout(() => {
		backOnlineBanner = false;
		backOnlineTimerId = null;
	}, BACK_ONLINE_DURATION);
}

function clearBackOnlineTimer(): void {
	if (backOnlineTimerId !== null) {
		clearTimeout(backOnlineTimerId);
		backOnlineTimerId = null;
	}
}

function showMaintenance(): void {
	maintenanceBanner = true;
}

function dismissBanner(): void {
	maintenanceBanner = false;
}

function clearOnLogout(): void {
	clearRateLimitTimer();
	clearBackOnlineTimer();
	isOffline = false;
	isServerUnreachable = false;
	isRateLimited = false;
	rateLimitExpiresAt = null;
	sessionExpired = false;
	returnUrl = null;
	maintenanceBanner = false;
	backOnlineBanner = false;
}

registerSessionStore(clearOnLogout);

export const errorStore = {
	get activeBanner(): ErrorBannerState | null {
		return computeActiveBanner();
	},
	get isRateLimited(): boolean {
		return isRateLimited;
	},
	get rateLimitExpiresAt(): number | null {
		return rateLimitExpiresAt;
	},
	get sessionExpired(): boolean {
		return sessionExpired;
	},
	get returnUrl(): string | null {
		return returnUrl;
	},
	get isOffline(): boolean {
		return isOffline;
	},
	get isServerUnreachable(): boolean {
		return isServerUnreachable;
	},
	setRateLimit,
	clearRateLimit,
	setSessionExpired,
	dismissSessionExpired,
	setOffline,
	clearOffline,
	showMaintenance,
	dismissBanner,
	clearOnLogout
};
