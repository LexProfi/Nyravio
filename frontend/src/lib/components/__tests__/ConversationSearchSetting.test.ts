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
import { cleanup, fireEvent, render, screen, waitFor } from '@testing-library/svelte';
import { afterEach, expect, it, vi } from 'vitest';
import ConversationSearchSetting from '../ConversationSearchSetting.svelte';

const api = vi.hoisted(() => ({ get: vi.fn(), put: vi.fn() }));
vi.mock('#lib/api/client.ts', () => ({ api }));
vi.mock('#lib/auth/service.svelte.ts', () => ({
	authService: { createSessionGuard: () => ({ isValid: () => true }) }
}));
afterEach(() => {
	cleanup();
	vi.resetAllMocks();
});

it('requires explicit consent, supports revocation and confirms uncertain writes', async () => {
	api.get.mockResolvedValue({ enabled: false });
	api.put.mockResolvedValueOnce({ enabled: true }).mockRejectedValueOnce(new Error('network'));
	render(ConversationSearchSetting);
	const check = () =>
		screen.getByRole('checkbox', { name: 'Allow conversation search' }) as HTMLInputElement;
	await waitFor(() => expect(check().disabled).toBe(false));
	expect(check().checked).toBe(false);
	expect(api.put).not.toHaveBeenCalled();
	await fireEvent.click(check());
	await waitFor(() =>
		expect(api.put).toHaveBeenCalledWith('/api/preferences/conversation-search', { enabled: true })
	);
	await waitFor(() => expect(check().disabled).toBe(false));
	expect(check().checked).toBe(true);
	await fireEvent.click(check());
	await screen.findByRole('alert');
	expect(api.put).toHaveBeenLastCalledWith('/api/preferences/conversation-search', {
		enabled: false
	});
	await fireEvent.click(screen.getByRole('button', { name: 'Check again' }));
	await waitFor(() => expect(check().checked).toBe(false));
});
