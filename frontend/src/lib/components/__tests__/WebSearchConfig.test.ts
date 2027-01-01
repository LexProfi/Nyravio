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
import { describe, it, expect, vi, afterEach } from 'vitest';
import { render, screen, cleanup, waitFor, fireEvent } from '@testing-library/svelte';
import { HttpError } from '#lib/api/types.ts';

vi.mock('#lib/admin/api.ts', () => ({
	adminApi: {
		getConfig: vi.fn(),
		writeConfig: vi.fn()
	}
}));

vi.mock('svelte-sonner', () => ({
	toast: { success: vi.fn(), error: vi.fn() }
}));

import { adminApi } from '#lib/admin/api.ts';
import { toast } from 'svelte-sonner';
import WebSearchConfig from '../admin/WebSearchConfig.svelte';

afterEach(() => {
	cleanup();
	vi.clearAllMocks();
});

const FULL_CONFIG = {
	configKey: 'web_search',
	value: {
		enabled: true,
		provider: 'brave',
		resultCount: 10,
		credential: { $secret: 'redacted' },
		selfHostedUrl: null,
		timeoutSeconds: 20,
		maxQueryLength: 500,
		maxContentLength: 1000,
		toolModeEnabled: true,
		pipelineModeEnabled: true
	},
	description: null,
	updatedBy: null,
	updatedAt: null
};

describe('WebSearchConfig', () => {
	it('renders loading state initially', () => {
		vi.mocked(adminApi.getConfig).mockReturnValue(new Promise(() => {}));
		render(WebSearchConfig);
		expect(document.querySelector('.loading-state')).toBeTruthy();
	});

	it('loads and displays config from server', async () => {
		vi.mocked(adminApi.getConfig).mockResolvedValue(FULL_CONFIG);
		render(WebSearchConfig);
		await waitFor(() => {
			expect(screen.getByLabelText('Web search enabled')).toBeTruthy();
		});
		const enabledCheckbox = screen.getByLabelText('Web search enabled') as HTMLInputElement;
		expect(enabledCheckbox.checked).toBe(true);
		const providerSelect = screen.getByLabelText('Search provider') as HTMLSelectElement;
		expect(providerSelect.value).toBe('brave');
		const credInput = screen.getByLabelText('Credential') as HTMLInputElement;
		expect(credInput.value).toBe('');
	});

	it('falls back to defaults on 404', async () => {
		vi.mocked(adminApi.getConfig).mockRejectedValue(
			new HttpError(404, { status: 404, message: 'Not Found' })
		);
		render(WebSearchConfig);
		await waitFor(() => {
			expect(screen.getByLabelText('Web search enabled')).toBeTruthy();
		});
		const enabledCheckbox = screen.getByLabelText('Web search enabled') as HTMLInputElement;
		expect(enabledCheckbox.checked).toBe(false);
		const providerSelect = screen.getByLabelText('Search provider') as HTMLSelectElement;
		expect(providerSelect.value).toBe('tavily');
	});

	it('shows error state on non-404 failure', async () => {
		vi.mocked(adminApi.getConfig).mockRejectedValue(new Error('Network error'));
		render(WebSearchConfig);
		await waitFor(() => {
			expect(screen.getByText('Network error')).toBeTruthy();
		});
	});

	it('save button is disabled when no changes', async () => {
		vi.mocked(adminApi.getConfig).mockResolvedValue(FULL_CONFIG);
		render(WebSearchConfig);
		await waitFor(() => {
			expect(screen.getByLabelText('Web search enabled')).toBeTruthy();
		});
		const saveBtn = screen.getByText('Save changes').closest('button')!;
		expect(saveBtn.disabled).toBe(true);
	});

	it('save button enables when field changes', async () => {
		vi.mocked(adminApi.getConfig).mockResolvedValue(FULL_CONFIG);
		render(WebSearchConfig);
		await waitFor(() => {
			expect(screen.getByLabelText('Web search enabled')).toBeTruthy();
		});
		await fireEvent.click(screen.getByLabelText('Web search enabled'));
		const saveBtn = screen.getByText('Save changes').closest('button')!;
		expect(saveBtn.disabled).toBe(false);
	});

	it('saves config with correct payload', async () => {
		vi.mocked(adminApi.getConfig).mockResolvedValue(FULL_CONFIG);
		vi.mocked(adminApi.writeConfig).mockResolvedValue(FULL_CONFIG);
		render(WebSearchConfig);
		await waitFor(() => {
			expect(screen.getByLabelText('Web search enabled')).toBeTruthy();
		});
		await fireEvent.click(screen.getByLabelText('Web search enabled'));
		await fireEvent.click(screen.getByText('Save changes').closest('button')!);
		await waitFor(() => {
			expect(adminApi.writeConfig).toHaveBeenCalledWith('web_search', {
				expectedVersion: 'absent',
				value: expect.objectContaining({
					enabled: false,
					provider: 'brave',
					resultCount: 10
				})
			});
		});
		const sent = vi.mocked(adminApi.writeConfig).mock.calls[0][1].value;
		expect(sent).not.toHaveProperty('credential');
		expect(sent).not.toHaveProperty('selfHostedUrl');
		expect(toast.success).toHaveBeenCalledWith('Web search configuration saved');
	});

	it('shows error toast on save failure', async () => {
		vi.mocked(adminApi.getConfig).mockResolvedValue(FULL_CONFIG);
		vi.mocked(adminApi.writeConfig).mockRejectedValue(new Error('Save failed'));
		render(WebSearchConfig);
		await waitFor(() => {
			expect(screen.getByLabelText('Web search enabled')).toBeTruthy();
		});
		await fireEvent.click(screen.getByLabelText('Web search enabled'));
		await fireEvent.click(screen.getByText('Save changes').closest('button')!);
		await waitFor(() => {
			expect(toast.error).toHaveBeenCalledWith('Save failed');
		});
	});

	it('reset restores default values', async () => {
		vi.mocked(adminApi.getConfig).mockResolvedValue(FULL_CONFIG);
		render(WebSearchConfig);
		await waitFor(() => {
			expect(screen.getByLabelText('Web search enabled')).toBeTruthy();
		});
		await fireEvent.click(screen.getByText('Reset to defaults').closest('button')!);
		const enabledCheckbox = screen.getByLabelText('Web search enabled') as HTMLInputElement;
		expect(enabledCheckbox.checked).toBe(false);
		const providerSelect = screen.getByLabelText('Search provider') as HTMLSelectElement;
		expect(providerSelect.value).toBe('tavily');
	});

	it('retry button reloads config', async () => {
		vi.mocked(adminApi.getConfig).mockRejectedValueOnce(new Error('Network error'));
		render(WebSearchConfig);
		await waitFor(() => {
			expect(screen.getByText('Network error')).toBeTruthy();
		});
		vi.mocked(adminApi.getConfig).mockResolvedValue(FULL_CONFIG);
		await fireEvent.click(screen.getByText('Retry').closest('button')!);
		await waitFor(() => {
			expect(screen.getByLabelText('Web search enabled')).toBeTruthy();
		});
		expect(adminApi.getConfig).toHaveBeenCalledTimes(2);
	});

	it('hides selfHostedUrl when provider is not searxng', async () => {
		vi.mocked(adminApi.getConfig).mockResolvedValue(FULL_CONFIG);
		render(WebSearchConfig);
		await waitFor(() => {
			expect(screen.getByLabelText('Web search enabled')).toBeTruthy();
		});
		expect(screen.queryByLabelText('SearXNG instance URL')).toBeNull();
	});

	it('conditionally shows selfHostedUrl for searxng', async () => {
		const searxngConfig = {
			...FULL_CONFIG,
			value: { ...FULL_CONFIG.value, provider: 'searxng', selfHostedUrl: 'https://my.searxng' }
		};
		vi.mocked(adminApi.getConfig).mockResolvedValue(searxngConfig);
		render(WebSearchConfig);
		await waitFor(() => {
			expect(screen.getByLabelText('SearXNG instance URL')).toBeTruthy();
		});
		const urlInput = screen.getByLabelText('SearXNG instance URL') as HTMLInputElement;
		expect(urlInput.value).toBe('https://my.searxng');
		vi.mocked(adminApi.writeConfig).mockResolvedValue(searxngConfig);
		await fireEvent.input(urlInput, { target: { value: 'https://updated.invalid' } });
		expect(screen.queryByLabelText('Credential')).toBeNull();
		await fireEvent.click(screen.getByText('Save changes').closest('button')!);
		const sent = vi.mocked(adminApi.writeConfig).mock.calls[0][1].value;
		expect(sent).toMatchObject({ selfHostedUrl: 'https://updated.invalid' });
		expect(sent).not.toHaveProperty('credential');
	});
	it('clears an unsaved reference on provider changes and never enables legacy prefetch', async () => {
		vi.mocked(adminApi.getConfig).mockResolvedValue(FULL_CONFIG);
		render(WebSearchConfig);
		const provider = await screen.findByLabelText('Search provider');
		const secret = screen.getByLabelText('Credential') as HTMLInputElement;
		await fireEvent.input(secret, { target: { value: 'env:BRAVE_TEST' } });
		await fireEvent.change(provider, { target: { value: 'tavily' } });
		expect(secret.value).toBe('');
		expect(screen.queryByText('Pipeline mode')).toBeNull();
		await fireEvent.click(screen.getByText('Save changes').closest('button')!);
		expect(adminApi.writeConfig).not.toHaveBeenCalled();
	});
});
