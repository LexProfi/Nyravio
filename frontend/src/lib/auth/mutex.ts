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

/**
 * Promise-based mutex for environments without the Web Locks API
 * (SSR, jsdom test runners, older browsers). Tasks execute
 * sequentially — a failing task does not poison the chain for
 * subsequent callers.
 */
export function createMutex(): { request<T>(task: () => Promise<T>): Promise<T> } {
	let queue: Promise<unknown> = Promise.resolve();

	return {
		async request<T>(task: () => Promise<T>): Promise<T> {
			const myTurn = queue.then(() => task());
			queue = myTurn.catch(() => {});
			return myTurn;
		}
	};
}
