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

// @vitest-environment jsdom
import { describe, it, expect, vi, beforeEach, afterEach } from 'vitest';
import { render, screen, cleanup, waitFor } from '@testing-library/svelte';
import SettingsApiKeysTab from '../SettingsApiKeysTab.svelte';

vi.mock('#lib/api/client.ts', () => ({
	api: {
		get: vi.fn(),
		post: vi.fn(),
		delete: vi.fn()
	}
}));

vi.mock('svelte-sonner', () => ({
	toast: { success: vi.fn(), error: vi.fn() }
}));

import { api } from '#lib/api/client.ts';

beforeEach(() => {
	vi.clearAllMocks();
});

afterEach(() => {
	cleanup();
});

describe('SettingsApiKeysTab', () => {
	it('renders loading spinner initially', () => {
		vi.mocked(api.get).mockReturnValue(new Promise(() => {}));
		render(SettingsApiKeysTab);
		expect(document.querySelector('[class*="tab-loading"]')).toBeTruthy();
	});

	it('renders generate button when no key exists', async () => {
		vi.mocked(api.get).mockResolvedValue({
			hasKey: false,
			expiresAt: '',
			expired: false
		});

		render(SettingsApiKeysTab);

		await waitFor(() => {
			expect(screen.getByText('Generate API Key')).toBeTruthy();
		});
	});

	it('renders active key status when key exists', async () => {
		vi.mocked(api.get).mockResolvedValue({
			hasKey: true,
			expiresAt: '2027-01-01T00:00:00Z',
			expired: false
		});

		render(SettingsApiKeysTab);

		await waitFor(() => {
			expect(screen.getByText('Active')).toBeTruthy();
			expect(screen.getByText('Regenerate')).toBeTruthy();
			expect(screen.getByText('Revoke')).toBeTruthy();
		});
	});

	it('renders expired badge when key is expired', async () => {
		vi.mocked(api.get).mockResolvedValue({
			hasKey: true,
			expiresAt: '2020-01-01T00:00:00Z',
			expired: true
		});

		render(SettingsApiKeysTab);

		await waitFor(() => {
			expect(screen.getByText('Expired')).toBeTruthy();
		});
	});

	it('shows section title and description', async () => {
		vi.mocked(api.get).mockResolvedValue({
			hasKey: false,
			expiresAt: '',
			expired: false
		});

		render(SettingsApiKeysTab);

		await waitFor(() => {
			expect(screen.getByText('API Key')).toBeTruthy();
			expect(screen.getByText(/Use an API key to authenticate programmatic access/)).toBeTruthy();
		});
	});

	it('shows expiration select when generating new key', async () => {
		vi.mocked(api.get).mockResolvedValue({
			hasKey: false,
			expiresAt: '',
			expired: false
		});

		render(SettingsApiKeysTab);

		await waitFor(() => {
			expect(screen.getByLabelText('Expiration')).toBeTruthy();
		});
	});
});
