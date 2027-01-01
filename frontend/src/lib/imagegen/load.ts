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
import { fetchImageUrl } from '#lib/api/client.ts';

// Share download/decode slots across messages without caching private blobs.
let active = 0;
const queue = new Set<() => void>();
export function loadImage(
	id: string,
	ready: (src: string) => void,
	fail: (status: number) => void
) {
	const controller = new AbortController();
	const { signal } = controller;
	let url = '';
	function release() {
		if (url) URL.revokeObjectURL(url);
		url = '';
	}
	async function start() {
		queue.delete(start);
		active++;
		try {
			url = await fetchImageUrl(id, signal);
			if (signal.aborted) return;
			const img = new Image();
			img.src = url;
			if (img.decode) await img.decode();
			if (!signal.aborted) ready(url);
		} catch (error) {
			if (!signal.aborted) fail(url ? -1 : ((error as { status?: number })?.status ?? 0));
			release();
		} finally {
			if (signal.aborted) release();
			active--;
			queue.values().next().value?.();
		}
	}
	if (active < 4) void start();
	else queue.add(start);
	return () => {
		queue.delete(start);
		controller.abort();
		release();
	};
}
