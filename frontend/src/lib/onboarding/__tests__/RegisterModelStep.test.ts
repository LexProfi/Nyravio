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

vi.mock('#lib/api/client.ts', () => ({
	api: {
		get: vi.fn(async (url: string) =>
			url.includes('capacity')
				? { global: 128000, effective: 4096, reserve: 512, input: 3584 }
				: {
						status: 'OK',
						items: [
							{ id: 'gpt-4o', name: 'GPT-4o' },
							{ id: 'gpt-4o-mini', name: 'GPT-4o Mini' }
						]
					}
		)
	}
}));
vi.mock('#lib/admin/api.ts', () => ({
	adminApi: {
		listLlmProviders: vi.fn(),
		createModel: vi.fn()
	}
}));

vi.mock('#lib/model/store.svelte.ts', () => ({
	modelStore: {
		refreshModels: vi.fn().mockResolvedValue(undefined)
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
import { modelStore } from '#lib/model/store.svelte.ts';
import { toast } from 'svelte-sonner';
import RegisterModelStep from '../steps/RegisterModelStep.svelte';

afterEach(() => {
	cleanup();
	vi.clearAllMocks();
});

const MOCK_PROVIDER = {
	providerType: 'OPENAI_COMPATIBLE' as const,
	connectionIndex: 0,
	baseUrl: 'https://api.openai.com/v1',
	credentialHint: 'sk-...xyz',
	authStrategy: 'BEARER_TOKEN' as const,
	enabled: true,
	allowedModels: null,
	tags: null,
	customHeaders: null,
	timeouts: null
};

describe('RegisterModelStep', () => {
	it('auto-skips if no providers exist', async () => {
		vi.mocked(adminApi.listLlmProviders).mockResolvedValue([]);
		const oncontinue = vi.fn();
		render(RegisterModelStep, { props: { oncontinue } });

		await waitFor(() => {
			expect(oncontinue).toHaveBeenCalled();
		});
		expect(toast.info).toHaveBeenCalled();
	});

	it('loads the actual catalogue only on request', async () => {
		vi.mocked(adminApi.listLlmProviders).mockResolvedValue([MOCK_PROVIDER]);
		render(RegisterModelStep, { props: { oncontinue: vi.fn() } });

		expect(screen.queryByText(/GPT-4o/)).toBeNull();
		const browse = await screen.findByRole('button', { name: 'Browse models' });
		expect(browse.getAttribute('type')).toBe('button');
		await fireEvent.click(browse);
		await screen.findByText('gpt-4o · GPT-4o');
		expect(screen.getByText('gpt-4o-mini · GPT-4o Mini')).toBeTruthy();
	});

	it('selecting suggestion fills display name and model ID', async () => {
		vi.mocked(adminApi.listLlmProviders).mockResolvedValue([MOCK_PROVIDER]);
		render(RegisterModelStep, { props: { oncontinue: vi.fn() } });

		expect(screen.queryByText(/GPT-4o/)).toBeNull();
		const browse = await screen.findByRole('button', { name: 'Browse models' });
		expect(browse.getAttribute('type')).toBe('button');
		await fireEvent.click(browse);
		await screen.findByText('gpt-4o · GPT-4o');

		await fireEvent.click(screen.getByText('gpt-4o · GPT-4o'));

		const nameInput = screen.getByLabelText('Display name') as HTMLInputElement;
		const idInput = screen.getByLabelText('Model ID') as HTMLInputElement;
		expect(nameInput.value).toBe('GPT-4o');
		expect(idInput.value).toBe('gpt-4o');
	});

	it('updates suggested names but preserves manual names and requires an explicit window choice', async () => {
		vi.mocked(adminApi.listLlmProviders).mockResolvedValue([MOCK_PROVIDER]);
		render(RegisterModelStep, { props: { oncontinue: vi.fn() } });
		await fireEvent.click(await screen.findByText('Browse models'));
		const first = await screen.findByText('gpt-4o · GPT-4o');
		const second = screen.getByText('gpt-4o-mini · GPT-4o Mini');
		const name = screen.getByLabelText('Display name') as HTMLInputElement;
		await fireEvent.click(first);
		await fireEvent.click(second);
		expect(name.value).toBe('GPT-4o Mini');
		const submit = screen.getByText('Register model').closest('button')!;
		expect(submit.disabled).toBe(true);
		await fireEvent.click(screen.getByLabelText('Inherit global limit'));
		expect(submit.disabled).toBe(false);
		await fireEvent.input(name, { target: { value: 'gpt-4o-mini' } });
		await fireEvent.click(first);
		expect(name.value).toBe('gpt-4o-mini');
		expect(submit.disabled).toBe(true);
		await fireEvent.input(name, { target: { value: '' } });
		await fireEvent.click(second);
		expect(name.value).toBe('GPT-4o Mini');
	});

	it('calls adminApi.createModel on save', async () => {
		vi.mocked(adminApi.listLlmProviders).mockResolvedValue([MOCK_PROVIDER]);
		vi.mocked(adminApi.createModel).mockResolvedValue({
			id: 'm1',
			displayName: 'GPT-4o',
			baseModelId: 'gpt-4o'
		} as unknown as Awaited<ReturnType<typeof adminApi.createModel>>);

		const oncontinue = vi.fn();
		render(RegisterModelStep, { props: { oncontinue } });

		expect(screen.queryByText(/GPT-4o/)).toBeNull();
		const browse = await screen.findByRole('button', { name: 'Browse models' });
		expect(browse.getAttribute('type')).toBe('button');
		await fireEvent.click(browse);
		await screen.findByText('gpt-4o · GPT-4o');

		await fireEvent.click(screen.getByText('gpt-4o · GPT-4o'));
		expect(screen.getByText('Register model').closest('button')!.disabled).toBe(true);
		await fireEvent.click(screen.getByLabelText('Inherit global limit'));
		await fireEvent.click(screen.getByText('Register model').closest('button')!);

		await waitFor(() => {
			expect(adminApi.createModel).toHaveBeenCalledWith(
				expect.objectContaining({
					displayName: 'GPT-4o',
					baseModelId: 'gpt-4o',
					providerConnectionId: '0',
					visibility: 'TENANT_WIDE'
				})
			);
		});
		expect(modelStore.refreshModels).toHaveBeenCalled();
		expect(oncontinue).toHaveBeenCalled();
	});

	it('skip button calls oncontinue', async () => {
		vi.mocked(adminApi.listLlmProviders).mockResolvedValue([MOCK_PROVIDER]);
		const oncontinue = vi.fn();
		render(RegisterModelStep, { props: { oncontinue } });

		await waitFor(() => {
			expect(screen.getByText('Skip for now')).toBeTruthy();
		});

		await fireEvent.click(screen.getByText('Skip for now').closest('button')!);
		expect(oncontinue).toHaveBeenCalled();
	});

	it('clears the discovered ID on connection change but keeps manually entered IDs', async () => {
		vi.mocked(adminApi.listLlmProviders).mockResolvedValue([
			MOCK_PROVIDER,
			{
				...MOCK_PROVIDER,
				connectionIndex: 1,
				providerType: 'ANTHROPIC' as const,
				baseUrl: 'https://api.anthropic.com'
			}
		]);
		render(RegisterModelStep, { props: { oncontinue: vi.fn() } });

		await waitFor(() => {
			expect(screen.getByLabelText('Provider')).toBeTruthy();
		});
		const select = screen.getByLabelText('Provider') as HTMLSelectElement;
		const change = async (index: number) => {
			select.selectedIndex = index;
			await fireEvent.change(select);
		};
		await change(1);
		await fireEvent.click(screen.getByText('Browse models'));
		await fireEvent.click(await screen.findByText('gpt-4o · GPT-4o'));
		const id = screen.getByLabelText('Model ID') as HTMLInputElement;
		expect(id.value).toBe('gpt-4o');
		await change(2);
		expect(id.value).toBe('');
		await fireEvent.input(id, { target: { value: 'manual' } });
		await change(1);
		expect(id.value).toBe('manual');
	});
});
