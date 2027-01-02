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
		listLlmProviders: vi.fn(async () => []),
		getConfig: vi.fn(),
		writeConfig: vi.fn()
	}
}));

vi.mock('svelte-sonner', () => ({
	toast: { success: vi.fn(), error: vi.fn() }
}));

import { adminApi } from '#lib/admin/api.ts';
import { toast } from 'svelte-sonner';
import ImageGenerationConfig from '../admin/ImageGenerationConfig.svelte';

afterEach(() => {
	cleanup();
	vi.clearAllMocks();
});

const FULL_CONFIG = {
	configKey: 'image_generation',
	value: {
		enabled: true,
		defaultProvider: 'openai',
		dailyQuotaPerTenant: 100,
		hourlyLimitPerUser: 20,
		safetyEnabled: true,
		safetyBlocklist: ['violence', 'nsfw'],
		maxImagesPerRequest: 4,
		allowedSizes: ['1024x1024', '1024x1792', '1792x1024'],
		defaultSize: '1024x1024',
		defaultQuality: 'standard',
		defaultStyle: 'natural',
		callTimeoutSeconds: 60,
		downloadTimeoutSeconds: 30
	},
	description: null,
	updatedBy: null,
	updatedAt: null
};

describe('ImageGenerationConfig', () => {
	it('renders loading state initially', () => {
		vi.mocked(adminApi.getConfig).mockReturnValue(new Promise(() => {}));
		render(ImageGenerationConfig);
		expect(document.querySelector('.loading-state')).toBeTruthy();
	});

	it('loads and displays config from server', async () => {
		vi.mocked(adminApi.getConfig).mockResolvedValue(FULL_CONFIG);
		render(ImageGenerationConfig);
		await waitFor(() => {
			expect(screen.getByText('Image generation enabled')).toBeTruthy();
		});
		const enabledCheckbox = document.querySelector('input[type="checkbox"]') as HTMLInputElement;
		expect(enabledCheckbox.checked).toBe(true);
		const providerInput = screen.getByLabelText('Default provider') as HTMLInputElement;
		expect(providerInput.value).toBe('openai');
		const dailyInput = screen.getByLabelText('Daily quota (tenant)') as HTMLInputElement;
		expect(dailyInput.value).toBe('100');
	});

	it('falls back to defaults on 404', async () => {
		vi.mocked(adminApi.getConfig).mockRejectedValue(
			new HttpError(404, { status: 404, message: 'Not Found' })
		);
		render(ImageGenerationConfig);
		await waitFor(() => {
			expect(screen.getByText('Image generation enabled')).toBeTruthy();
		});
		const enabledCheckbox = document.querySelector('input[type="checkbox"]') as HTMLInputElement;
		expect(enabledCheckbox.checked).toBe(false);
		const providerInput = screen.getByLabelText('Default provider') as HTMLInputElement;
		expect(providerInput.value).toBe('openai');
	});

	it('shows error state on non-404 failure', async () => {
		vi.mocked(adminApi.getConfig).mockRejectedValue(new Error('Network error'));
		render(ImageGenerationConfig);
		await waitFor(() => {
			expect(screen.getByText('Network error')).toBeTruthy();
		});
	});

	it('save button is disabled when no changes', async () => {
		vi.mocked(adminApi.getConfig).mockResolvedValue(FULL_CONFIG);
		render(ImageGenerationConfig);
		await waitFor(() => {
			expect(screen.getByText('Image generation enabled')).toBeTruthy();
		});
		const saveBtn = screen.getByText('Save changes').closest('button')!;
		expect(saveBtn.disabled).toBe(true);
	});

	it('save button enables when field changes', async () => {
		vi.mocked(adminApi.getConfig).mockResolvedValue(FULL_CONFIG);
		render(ImageGenerationConfig);
		await waitFor(() => {
			expect(screen.getByText('Image generation enabled')).toBeTruthy();
		});
		const enabledCheckbox = document.querySelector('input[type="checkbox"]') as HTMLInputElement;
		await fireEvent.click(enabledCheckbox);
		const saveBtn = screen.getByText('Save changes').closest('button')!;
		expect(saveBtn.disabled).toBe(false);
	});

	it('saves config with correct payload', async () => {
		vi.mocked(adminApi.getConfig).mockResolvedValue(FULL_CONFIG);
		vi.mocked(adminApi.writeConfig).mockResolvedValue(FULL_CONFIG);
		render(ImageGenerationConfig);
		await waitFor(() => {
			expect(screen.getByText('Image generation enabled')).toBeTruthy();
		});
		const enabledCheckbox = document.querySelector('input[type="checkbox"]') as HTMLInputElement;
		await fireEvent.click(enabledCheckbox);
		await fireEvent.click(screen.getByText('Save changes').closest('button')!);
		await waitFor(() => {
			expect(adminApi.writeConfig).toHaveBeenCalledWith('image_generation', {
				expectedVersion: 'absent',
				value: expect.objectContaining({
					enabled: false,
					defaultProvider: 'openai',
					dailyQuotaPerTenant: 100,
					hourlyLimitPerUser: 20,
					safetyEnabled: true,
					safetyBlocklist: ['violence', 'nsfw'],
					maxImagesPerRequest: 4,
					defaultSize: '1024x1024',
					defaultQuality: 'standard',
					outputFormat: 'png',
					callTimeoutSeconds: 60
				})
			});
		});
		expect(vi.mocked(adminApi.writeConfig).mock.calls[0][1].value).not.toHaveProperty(
			'downloadTimeoutSeconds'
		);
		expect(toast.success).toHaveBeenCalledWith('Image generation configuration saved');
	});

	it('shows error toast on save failure', async () => {
		vi.mocked(adminApi.getConfig).mockResolvedValue(FULL_CONFIG);
		vi.mocked(adminApi.writeConfig).mockRejectedValue(new Error('Save failed'));
		render(ImageGenerationConfig);
		await waitFor(() => {
			expect(screen.getByText('Image generation enabled')).toBeTruthy();
		});
		const enabledCheckbox = document.querySelector('input[type="checkbox"]') as HTMLInputElement;
		await fireEvent.click(enabledCheckbox);
		await fireEvent.click(screen.getByText('Save changes').closest('button')!);
		await waitFor(() => {
			expect(toast.error).toHaveBeenCalledWith('Save failed');
		});
	});

	it('reset restores default values', async () => {
		vi.mocked(adminApi.getConfig).mockResolvedValue(FULL_CONFIG);
		render(ImageGenerationConfig);
		await waitFor(() => {
			expect(screen.getByText('Image generation enabled')).toBeTruthy();
		});
		await fireEvent.click(screen.getByText('Reset to defaults').closest('button')!);
		const enabledCheckbox = document.querySelector('input[type="checkbox"]') as HTMLInputElement;
		expect(enabledCheckbox.checked).toBe(false);
		const dailyInput = screen.getByLabelText('Daily quota (tenant)') as HTMLInputElement;
		expect(dailyInput.value).toBe('100');
		const hourlyInput = screen.getByLabelText('Hourly limit (user)') as HTMLInputElement;
		expect(hourlyInput.value).toBe('20');
	});

	it('retry button reloads config', async () => {
		vi.mocked(adminApi.getConfig).mockRejectedValueOnce(new Error('Network error'));
		render(ImageGenerationConfig);
		await waitFor(() => {
			expect(screen.getByText('Network error')).toBeTruthy();
		});
		vi.mocked(adminApi.getConfig).mockResolvedValue(FULL_CONFIG);
		await fireEvent.click(screen.getByText('Retry').closest('button')!);
		await waitFor(() => {
			expect(screen.getByText('Image generation enabled')).toBeTruthy();
		});
		expect(adminApi.getConfig).toHaveBeenCalledTimes(2);
	});

	it('displays safety blocklist as newline-separated text', async () => {
		vi.mocked(adminApi.getConfig).mockResolvedValue(FULL_CONFIG);
		render(ImageGenerationConfig);
		await waitFor(() => {
			expect(screen.getByText('Image generation enabled')).toBeTruthy();
		});
		const textarea = screen.getByLabelText('Safety blocklist') as HTMLTextAreaElement;
		expect(textarea.value).toBe('violence\nnsfw');
	});

	it('keeps unsupported saved sizes visible until explicitly removed', async () => {
		vi.mocked(adminApi.getConfig).mockResolvedValue(FULL_CONFIG);
		render(ImageGenerationConfig);
		await waitFor(() => {
			expect(screen.getByText('Image generation enabled')).toBeTruthy();
		});
		for (const name of ['1024x1024', '1024x1792 (unsupported)', '1792x1024 (unsupported)']) {
			expect((screen.getByRole('checkbox', { name }) as HTMLInputElement).checked).toBe(true);
		}
	});
});

it('resets extended quality when switching to an older model', async () => {
	vi.mocked(adminApi.getConfig).mockResolvedValue({
		...FULL_CONFIG,
		value: { ...FULL_CONFIG.value, modelId: 'gpt-image-2.6-flare', defaultQuality: 'max' }
	});
	render(ImageGenerationConfig);
	const model = await screen.findByLabelText('Image model');
	const quality = screen.getByLabelText('Default quality') as HTMLSelectElement;
	expect(quality.value).toBe('max');
	await fireEvent.input(model, { target: { value: 'gpt-image-2' } });
	expect(quality.value).toBe('auto');
});

it('limits defaults to the checked sizes and retains at least one supported choice', async () => {
	vi.mocked(adminApi.getConfig).mockRejectedValue(
		new HttpError(404, { status: 404, message: 'Not Found' })
	);
	render(ImageGenerationConfig);
	const select = (await screen.findByLabelText('Default size')) as HTMLSelectElement;
	await fireEvent.click(screen.getByRole('checkbox', { name: '1024x1024' }));
	expect([...select.options].map((o) => o.value)).toEqual(['1024x1536', '1536x1024']);
	expect(select.value).toBe('1024x1536');
	await fireEvent.click(screen.getByRole('checkbox', { name: '1024x1536' }));
	expect((screen.getByRole('checkbox', { name: '1536x1024' }) as HTMLInputElement).disabled).toBe(
		true
	);
});
