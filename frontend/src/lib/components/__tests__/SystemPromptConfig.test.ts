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
import { render, screen, cleanup, waitFor } from '@testing-library/svelte';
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
import SystemPromptConfig from '../admin/SystemPromptConfig.svelte';

afterEach(() => {
	cleanup();
	vi.clearAllMocks();
});

describe('SystemPromptConfig', () => {
	it('renders loading state initially', () => {
		vi.mocked(adminApi.getConfig).mockReturnValue(new Promise(() => {}));
		render(SystemPromptConfig);
		expect(document.querySelector('.loading-state')).toBeTruthy();
	});

	it('renders form after loading config', async () => {
		vi.mocked(adminApi.getConfig).mockResolvedValue({
			configKey: 'llm.system-prompt',
			value: { default: 'Test prompt', threadOverrideMode: 'replace' },
			description: null,
			updatedBy: null,
			updatedAt: null
		});
		render(SystemPromptConfig);
		await waitFor(() => {
			expect(screen.getByLabelText('Default system instructions')).toBeTruthy();
		});
		const textarea = screen.getByLabelText('Default system instructions') as HTMLTextAreaElement;
		expect(textarea.value).toBe('Test prompt');
	});

	it('renders with defaults when config is 404', async () => {
		vi.mocked(adminApi.getConfig).mockRejectedValue(
			new HttpError(404, { status: 404, message: 'Not Found' })
		);
		render(SystemPromptConfig);
		await waitFor(() => {
			expect(screen.getByLabelText('Default system instructions')).toBeTruthy();
		});
		const textarea = screen.getByLabelText('Default system instructions') as HTMLTextAreaElement;
		expect(textarea.value).toBe('');
	});

	it('renders error state on non-404 failure', async () => {
		vi.mocked(adminApi.getConfig).mockRejectedValue(new Error('Network error'));
		render(SystemPromptConfig);
		await waitFor(() => {
			expect(screen.getByText('Network error')).toBeTruthy();
		});
	});

	it('shows replace and append radio options', async () => {
		vi.mocked(adminApi.getConfig).mockResolvedValue({
			configKey: 'llm.system-prompt',
			value: { threadOverrideMode: 'replace' },
			description: null,
			updatedBy: null,
			updatedAt: null
		});
		render(SystemPromptConfig);
		await waitFor(() => {
			expect(screen.getByText('Replace')).toBeTruthy();
			expect(screen.getByText('Append')).toBeTruthy();
		});
	});

	it('shows character count', async () => {
		vi.mocked(adminApi.getConfig).mockResolvedValue({
			configKey: 'llm.system-prompt',
			value: {},
			description: null,
			updatedBy: null,
			updatedAt: null
		});
		render(SystemPromptConfig);
		await waitFor(() => {
			expect(screen.getByText('0 / 32,768')).toBeTruthy();
		});
	});

	it('error state has alert role', async () => {
		vi.mocked(adminApi.getConfig).mockRejectedValue(new Error('Server error'));
		render(SystemPromptConfig);
		await waitFor(() => {
			expect(screen.getByRole('alert')).toBeTruthy();
		});
	});

	it('textarea has aria-describedby for hint', async () => {
		vi.mocked(adminApi.getConfig).mockResolvedValue({
			configKey: 'llm.system-prompt',
			value: { threadOverrideMode: 'replace' },
			description: null,
			updatedBy: null,
			updatedAt: null
		});
		render(SystemPromptConfig);
		await waitFor(() => {
			const textarea = screen.getByLabelText('Default system instructions');
			expect(textarea.getAttribute('aria-describedby')).toBe('sp-default-prompt-hint');
		});
	});
});
