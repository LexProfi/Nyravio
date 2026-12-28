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

/// <reference lib="webworker" />
/** @type {ServiceWorkerGlobalScope} */
const sw = /** @type {any} */ (self);

const CACHE_NAME = 'nyravio-shell-v1';

const SHELL_URLS = ['/', '/manifest.webmanifest'];

sw.addEventListener('install', (event) => {
	event.waitUntil(caches.open(CACHE_NAME).then((cache) => cache.addAll(SHELL_URLS)));
	sw.skipWaiting();
});

sw.addEventListener('activate', (event) => {
	event.waitUntil(
		caches
			.keys()
			.then((keys) =>
				Promise.all(keys.filter((key) => key !== CACHE_NAME).map((key) => caches.delete(key)))
			)
	);
	sw.clients.claim();
});

sw.addEventListener('fetch', (event) => {
	const { request } = event;
	const url = new URL(request.url);

	// Skip non-GET, cross-origin, API, and event stream requests
	if (
		request.method !== 'GET' ||
		url.origin !== sw.location.origin ||
		url.pathname.startsWith('/api/') ||
		url.pathname.startsWith('/health/') ||
		request.headers.get('accept')?.includes('text/event-stream')
	) {
		return;
	}

	// Versioned assets (hashed filenames) — cache-first
	if (url.pathname.match(/\.[a-f0-9]{8,}\./)) {
		event.respondWith(
			caches.match(request).then((cached) => {
				if (cached) return cached;
				return fetch(request).then((response) => {
					if (response.ok) {
						const clone = response.clone();
						caches.open(CACHE_NAME).then((cache) => cache.put(request, clone));
					}
					return response;
				});
			})
		);
		return;
	}

	// Navigation requests — network-first, fall back to cached shell
	if (request.mode === 'navigate') {
		event.respondWith(
			fetch(request).catch(() =>
				caches.match('/').then((cached) => cached || new Response('Offline', { status: 503 }))
			)
		);
		return;
	}

	// Other static assets — network-first with cache fallback
	event.respondWith(
		fetch(request)
			.then((response) => {
				if (response.ok) {
					const clone = response.clone();
					caches.open(CACHE_NAME).then((cache) => cache.put(request, clone));
				}
				return response;
			})
			.catch(() =>
				caches.match(request).then((cached) => cached || new Response('Offline', { status: 503 }))
			)
	);
});
