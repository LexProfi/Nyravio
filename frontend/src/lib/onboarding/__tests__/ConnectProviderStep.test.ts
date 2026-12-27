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
import { render, screen, cleanup, fireEvent, waitFor } from '@testing-library/svelte';

vi.mock('#lib/model/store.svelte.ts', () => ({ modelStore: { refreshModels: vi.fn() } }));
vi.mock('#lib/admin/api.ts', () => ({
	adminApi: {
		allowsNewLiterals: vi.fn().mockResolvedValue(true),
		createLlmProvider: vi.fn(),
		testLlmProvider: vi.fn()
	}
}));

vi.mock('#lib/api/types.ts', () => {
	class HttpError extends Error {
		status: number;
		body: { message?: string };
		constructor(status: number, body: { message?: string }) {
			super(body.message ?? 'error');
			this.status = status;
			this.body = body;
		}
	}
	return { HttpError };
});

vi.mock('svelte-sonner', () => ({
	toast: { success: vi.fn(), info: vi.fn(), error: vi.fn() }
}));

vi.mock('#lib/stores/reducedMotion.svelte.ts', () => ({
	reducedMotionStore: { active: true }
}));

import { adminApi } from '#lib/admin/api.ts';
import ConnectProviderStep from '../steps/ConnectProviderStep.svelte';

afterEach(() => {
	cleanup();
	vi.clearAllMocks();
});

describe('ConnectProviderStep', () => {
	it('renders provider cards', () => {
		render(ConnectProviderStep, { props: { oncontinue: vi.fn() } });
		expect(screen.getByText('OpenAI')).toBeTruthy();
		expect(screen.getByText('Anthropic')).toBeTruthy();
		expect(screen.getByText('Google AI')).toBeTruthy();
		expect(screen.getByText('Local (Ollama)')).toBeTruthy();
	});

	it('shows form after selecting provider', async () => {
		render(ConnectProviderStep, { props: { oncontinue: vi.fn() } });
		await fireEvent.click(screen.getByText('OpenAI'));
		expect(screen.getByLabelText('Base URL')).toBeTruthy();
		expect(screen.getByLabelText('API key')).toBeTruthy();
	});

	it('does not show API key for Local provider', async () => {
		render(ConnectProviderStep, { props: { oncontinue: vi.fn() } });
		await fireEvent.click(screen.getByText('Local (Ollama)'));
		expect(screen.getByLabelText('Base URL')).toBeTruthy();
		expect(screen.queryByLabelText('API key')).toBeNull();
	});

	it('pre-fills base URL for selected provider', async () => {
		render(ConnectProviderStep, { props: { oncontinue: vi.fn() } });
		await fireEvent.click(screen.getByText('Anthropic'));
		const urlInput = screen.getByLabelText('Base URL') as HTMLInputElement;
		expect(urlInput.value).toBe('https://api.anthropic.com');
	});

	it('save button disabled when API key empty for keyed provider', async () => {
		render(ConnectProviderStep, { props: { oncontinue: vi.fn() } });
		await fireEvent.click(screen.getByText('OpenAI'));
		const saveBtn = screen.getByText('Save connection').closest('button')!;
		expect(saveBtn.disabled).toBe(true);
	});

	it('calls adminApi.createLlmProvider on save', async () => {
		vi.mocked(adminApi.createLlmProvider).mockResolvedValue({
			providerType: 'OPENAI_COMPATIBLE',
			connectionIndex: 0,
			baseUrl: 'https://api.openai.com',
			credentialHint: 'sk-...xyz',
			authStrategy: 'BEARER_TOKEN',
			enabled: true,
			allowedModels: null,
			tags: null,
			customHeaders: null,
			timeouts: null
		});

		render(ConnectProviderStep, { props: { oncontinue: vi.fn() } });
		await fireEvent.click(screen.getByText('OpenAI'));
		const keyInput = screen.getByLabelText('API key') as HTMLInputElement;
		await fireEvent.input(keyInput, { target: { value: 'sk-test123' } });
		await fireEvent.click(screen.getByText('Save connection').closest('button')!);

		await waitFor(() => {
			expect(adminApi.createLlmProvider).toHaveBeenCalledWith(
				expect.objectContaining({
					providerType: 'OPENAI_COMPATIBLE',
					baseUrl: 'https://api.openai.com',
					credential: 'sk-test123',
					authStrategy: 'BEARER_TOKEN',
					enabled: true
				})
			);
		});
	});

	it('does not allow entering a literal when the operator requires managed credentials', async () => {
		vi.mocked(adminApi.allowsNewLiterals).mockResolvedValueOnce(false);
		render(ConnectProviderStep, { props: { oncontinue: vi.fn() } });
		await fireEvent.click(screen.getByText('OpenAI'));
		expect(screen.queryByLabelText('API key')).toBeNull();
		expect(screen.getByText('Save connection').closest('button')!.disabled).toBe(true);
		await fireEvent.click(screen.getByLabelText('Use operator-managed credential'));
		expect(screen.getByText('Save connection').closest('button')!.disabled).toBe(false);
	});
	it('shows test connection after save', async () => {
		vi.mocked(adminApi.createLlmProvider).mockResolvedValue({
			providerType: 'OPENAI_COMPATIBLE',
			connectionIndex: 0,
			baseUrl: 'https://api.openai.com',
			credentialHint: 'sk-...xyz',
			authStrategy: 'BEARER_TOKEN',
			enabled: true,
			allowedModels: null,
			tags: null,
			customHeaders: null,
			timeouts: null
		});

		render(ConnectProviderStep, { props: { oncontinue: vi.fn() } });
		await fireEvent.click(screen.getByText('OpenAI'));
		const keyInput = screen.getByLabelText('API key') as HTMLInputElement;
		await fireEvent.input(keyInput, { target: { value: 'sk-test123' } });
		await fireEvent.click(screen.getByText('Save connection').closest('button')!);

		await waitFor(() => {
			expect(adminApi.testLlmProvider).not.toHaveBeenCalled();
			expect(screen.queryByText('OpenAI connected')).toBeNull();
			expect(screen.getByText('OpenAI settings saved')).toBeTruthy();
			expect(screen.getByText('Test connection')).toBeTruthy();
		});
	});

	it('skip button calls oncontinue', async () => {
		const oncontinue = vi.fn();
		render(ConnectProviderStep, { props: { oncontinue } });
		await fireEvent.click(screen.getByText('Skip for now').closest('button')!);
		expect(oncontinue).toHaveBeenCalled();
	});
});
