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

import { errorStore } from './store.svelte.ts';

const HEALTH_ENDPOINT = '/health/live';
const FETCH_TIMEOUT = 5000;
const ONLINE_INTERVAL = 30000;
const RECOVERING_INITIAL = 5000;
const RECOVERING_MAX = 30000;
const FAILURE_THRESHOLD = 3;

let timerId: ReturnType<typeof setTimeout> | null = null;
let consecutiveFailures = 0;
let currentInterval = ONLINE_INTERVAL;
let running = false;
let tickInProgress = false;

async function checkHealth(): Promise<boolean> {
	try {
		const controller = new AbortController();
		const timeout = setTimeout(() => controller.abort(), FETCH_TIMEOUT);
		const response = await fetch(HEALTH_ENDPOINT, {
			method: 'GET',
			signal: controller.signal
		});
		clearTimeout(timeout);
		return response.ok || response.status === 404;
	} catch {
		return false;
	}
}

async function tick(): Promise<void> {
	if (!running || tickInProgress) return;
	tickInProgress = true;

	try {
		const browserOnline = typeof navigator !== 'undefined' ? navigator.onLine : true;

		if (!browserOnline) {
			consecutiveFailures = FAILURE_THRESHOLD;
			errorStore.setOffline(false);
			scheduleNext();
			return;
		}

		const healthy = await checkHealth();

		if (healthy) {
			if (consecutiveFailures >= FAILURE_THRESHOLD) {
				errorStore.clearOffline();
			}
			consecutiveFailures = 0;
			currentInterval = ONLINE_INTERVAL;
		} else {
			consecutiveFailures++;
			if (consecutiveFailures >= FAILURE_THRESHOLD) {
				errorStore.setOffline(true);
			}
			currentInterval = Math.min(
				RECOVERING_MAX,
				RECOVERING_INITIAL * Math.pow(2, Math.max(0, consecutiveFailures - FAILURE_THRESHOLD))
			);
		}

		scheduleNext();
	} finally {
		tickInProgress = false;
	}
}

function scheduleNext(): void {
	if (!running) return;
	timerId = setTimeout(tick, currentInterval);
}

function handleOnline(): void {
	if (!running) return;
	consecutiveFailures = 0;
	currentInterval = RECOVERING_INITIAL;
	cancelTimer();
	tick();
}

function handleOffline(): void {
	if (!running) return;
	consecutiveFailures = FAILURE_THRESHOLD;
	errorStore.setOffline(false);
	currentInterval = RECOVERING_INITIAL;
	cancelTimer();
	scheduleNext();
}

function cancelTimer(): void {
	if (timerId !== null) {
		clearTimeout(timerId);
		timerId = null;
	}
}

function start(): void {
	if (running) return;
	running = true;
	consecutiveFailures = 0;
	currentInterval = ONLINE_INTERVAL;

	if (typeof window !== 'undefined') {
		window.addEventListener('online', handleOnline);
		window.addEventListener('offline', handleOffline);
	}

	timerId = setTimeout(tick, currentInterval);
}

function stop(): void {
	running = false;
	cancelTimer();
	consecutiveFailures = 0;
	currentInterval = ONLINE_INTERVAL;
	tickInProgress = false;

	if (typeof window !== 'undefined') {
		window.removeEventListener('online', handleOnline);
		window.removeEventListener('offline', handleOffline);
	}
}

export const heartbeatService = {
	start,
	stop
};
