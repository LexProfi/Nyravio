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

import { describe, it, expect, vi } from 'vitest';
import { initAndLogin, useAuthBrowser } from './service-fixtures';

describe('session avatar URLs', () => {
	useAuthBrowser();

	it.each(['success', 'failure'])(
		'keeps the newest avatar after late %s and releases owned URLs',
		async (outcome) => {
			const auth = await initAndLogin();
			const revoke = vi.fn();
			vi.stubGlobal(
				'URL',
				class extends URL {
					static override createObjectURL = vi
						.fn()
						.mockReturnValueOnce('blob:new')
						.mockReturnValueOnce('blob:late');
					static override revokeObjectURL = revoke;
				}
			);
			let resolve!: (blob: Blob) => void;
			let reject!: (error: Error) => void;
			const pending = new Promise<Blob>((done, fail) => {
				resolve = done;
				reject = fail;
			});
			vi.mocked(fetch)
				.mockResolvedValueOnce({ ok: true, blob: () => pending } as Response)
				.mockResolvedValueOnce({ ok: true, blob: async () => new Blob() } as Response);
			auth.updateAvatarUrl('/old');
			auth.updateAvatarUrl('/new');
			await vi.advanceTimersByTimeAsync(0);
			expect(auth.avatarBlobUrl).toBe('blob:new');
			if (outcome === 'success') resolve(new Blob());
			else reject(new Error('late read failed'));
			await vi.advanceTimersByTimeAsync(0);
			expect(auth.avatarBlobUrl).toBe('blob:new');
			if (outcome === 'success') expect(revoke).toHaveBeenCalledExactlyOnceWith('blob:late');
			else expect(revoke).not.toHaveBeenCalled();
			auth.updateAvatarUrl(null);
			expect(auth.avatarBlobUrl).toBeNull();
			expect(revoke).toHaveBeenNthCalledWith(outcome === 'success' ? 2 : 1, 'blob:new');
		}
	);
});
