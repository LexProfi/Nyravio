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
 * Session-scoped store registry.  Every store that holds user data
 * registers a teardown callback here.  On logout / session revocation
 * the auth service calls {@link clearAllStores} once — no more manual
 * 30-line teardown chains in Sidebar.
 */
const teardowns: Set<() => void> = new Set();

export function registerSessionStore(teardown: () => void): void {
	teardowns.add(teardown);
}

export function clearAllStores(): void {
	for (const teardown of teardowns) {
		try {
			teardown();
		} catch {
			// Individual store cleanup must not break others
		}
	}
}
