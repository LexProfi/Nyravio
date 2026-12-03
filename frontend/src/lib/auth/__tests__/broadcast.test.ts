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
import {
	broadcastLogout,
	broadcastSessionCredentials,
	onAuthMessage,
	type AuthMessage
} from '../broadcast';

// Node.js v22 provides real BroadcastChannel — test with it directly.
// The module-level channel singleton is shared across all tests in this
// file, which is correct — it mirrors the real runtime behavior where
// the module is loaded once.

describe('broadcast', () => {
	beforeEach(() => {
		vi.restoreAllMocks();
	});

	it('broadcast functions execute without error', () => {
		// BroadcastChannel only delivers to OTHER channels with the same name,
		// not to the same channel instance. Since the module uses a singleton,
		// we verify the functions don't throw. Cross-channel delivery is tested
		// below via sender/receiver pairs.
		broadcastLogout('session-abc', 5);
		broadcastSessionCredentials({
			accessToken: 'token-123',
			csrfToken: null,
			user: { id: 'u', displayName: 'U', role: 'user', avatarUrl: null },
			expiresIn: 3600,
			tokenExpiresAt: Date.now() + 3_600_000,
			sessionId: 'session-abc',
			revision: 1
		});
	});

	it('onAuthMessage filters messages without revision', () => {
		// Create a second channel to simulate cross-tab delivery
		const sender = new BroadcastChannel('nyravio-auth');
		const received: AuthMessage[] = [];
		const unsub = onAuthMessage((msg) => received.push(msg));

		return new Promise<void>((resolve) => {
			// Valid message
			sender.postMessage({ type: 'logout', sessionId: null, revision: 1 });
			// Invalid: missing revision
			sender.postMessage({ type: 'logout', sessionId: null });
			// Invalid: not an object
			sender.postMessage('string');
			// Invalid: missing type
			sender.postMessage({ revision: 1 });

			setTimeout(() => {
				// Only the first (valid) message should have been passed to callback
				expect(received).toHaveLength(1);
				expect(received[0].type).toBe('logout');
				unsub();
				sender.close();
				resolve();
			}, 100);
		});
	});

	it('onAuthMessage delivers session-credentials messages', () => {
		const sender = new BroadcastChannel('nyravio-auth');
		const received: AuthMessage[] = [];
		const unsub = onAuthMessage((msg) => received.push(msg));

		const payload = {
			type: 'session-credentials' as const,
			accessToken: 'token-123',
			csrfToken: 'csrf-456',
			user: { id: 'user-1', displayName: 'Test', role: 'user', avatarUrl: null },
			expiresIn: 3600,
			tokenExpiresAt: Date.now() + 3_600_000,
			sessionId: 'session-abc',
			revision: 3
		};

		return new Promise<void>((resolve) => {
			sender.postMessage(payload);

			setTimeout(() => {
				expect(received).toHaveLength(1);
				expect(received[0].type).toBe('session-credentials');
				if (received[0].type === 'session-credentials') {
					expect(received[0].accessToken).toBe('token-123');
					expect(received[0].sessionId).toBe('session-abc');
					expect(received[0].revision).toBe(3);
				}
				unsub();
				sender.close();
				resolve();
			}, 100);
		});
	});

	it('onAuthMessage returns working unsubscribe function', () => {
		const sender = new BroadcastChannel('nyravio-auth');
		const received: AuthMessage[] = [];
		const unsub = onAuthMessage((msg) => received.push(msg));

		// Unsubscribe immediately
		unsub();

		return new Promise<void>((resolve) => {
			sender.postMessage({ type: 'logout', sessionId: null, revision: 1 });

			setTimeout(() => {
				// Should NOT have received the message
				expect(received).toHaveLength(0);
				sender.close();
				resolve();
			}, 100);
		});
	});
});
