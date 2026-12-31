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
import { render, fireEvent, screen, cleanup, waitFor } from '@testing-library/svelte';
import { HttpError } from '#lib/api/types.ts';

vi.mock('#lib/admin/api.ts', () => ({
	adminApi: {
		listLlmProviders: vi.fn(async () => [
			{
				baseUrl: 'https://api.openai.com/v1',
				providerType: 'OPENAI_COMPATIBLE',
				connectionIndex: 0,
				connectionName: 'Official',
				enabled: true
			},
			{ baseUrl: 'http://local:8000', providerType: 'LOCAL', connectionIndex: 9, enabled: true }
		]),
		getConfig: vi.fn(),
		writeConfig: vi.fn()
	}
}));

vi.mock('svelte-sonner', () => ({
	toast: { success: vi.fn(), error: vi.fn() }
}));

import { adminApi } from '#lib/admin/api.ts';
import SpeechToTextConfig from '../admin/SpeechToTextConfig.svelte';

afterEach(() => {
	cleanup();
	vi.clearAllMocks();
});

const FULL_CONFIG = {
	configKey: 'speech_to_text',
	value: {
		enabled: true,
		defaultProvider: 'openai',
		defaultLanguage: 'en',
		maxDurationSeconds: 300,
		maxFileSizeMb: 25,
		allowedFormats: ['webm', 'mp3', 'wav'],
		whisperModel: 'whisper-1',
		whisperEndpoint: '',
		callTimeoutSeconds: 60
	},
	description: null,
	updatedBy: null,
	updatedAt: null
};

describe('SpeechToTextConfig', () => {
	it('renders loading state initially', () => {
		vi.mocked(adminApi.getConfig).mockReturnValue(new Promise(() => {}));
		render(SpeechToTextConfig);
		expect(document.querySelector('.loading-state')).toBeTruthy();
	});

	it('loads and displays config from server', async () => {
		vi.mocked(adminApi.getConfig).mockResolvedValue(FULL_CONFIG);
		render(SpeechToTextConfig);
		await waitFor(() => {
			expect(screen.getByText('Speech-to-text enabled')).toBeTruthy();
		});
		const enabledCheckbox = document.querySelector('input[type="checkbox"]') as HTMLInputElement;
		expect(enabledCheckbox.checked).toBe(true);
		const languageInput = screen.getByLabelText('Default language') as HTMLInputElement;
		expect(languageInput.value).toBe('en');
		const modelInput = screen.getByLabelText('Transcription model') as HTMLInputElement;
		expect(modelInput.value).toBe('whisper-1');
	});

	it('falls back to defaults on 404', async () => {
		vi.mocked(adminApi.getConfig).mockRejectedValue(
			new HttpError(404, { status: 404, message: 'Not found' })
		);
		render(SpeechToTextConfig);
		await waitFor(() => {
			expect(screen.getByText('Speech-to-text enabled')).toBeTruthy();
		});
		const enabledCheckbox = document.querySelector('input[type="checkbox"]') as HTMLInputElement;
		expect(enabledCheckbox.checked).toBe(false);
	});

	it('shows error state on load failure', async () => {
		vi.mocked(adminApi.getConfig).mockRejectedValue(new Error('Network error'));
		render(SpeechToTextConfig);
		await waitFor(() => {
			expect(screen.getByText('Network error')).toBeTruthy();
		});
		expect(screen.getByText('Retry')).toBeTruthy();
	});
});

it('suggests a model only for a new official connection', async () => {
	vi.mocked(adminApi.getConfig).mockRejectedValue(
		new HttpError(404, { status: 404, message: 'Not found' })
	);
	render(SpeechToTextConfig);
	const select = await screen.findByLabelText('Transcription connection');
	const model = screen.getByLabelText('Transcription model') as HTMLInputElement;
	await fireEvent.change(select, { target: { value: '0' } });
	expect(model.value).toBe('gpt-transcribe');
	expect(
		screen.getByText('Audio destination · https://api.openai.com/v1/audio/transcriptions')
	).toBeTruthy();
	await fireEvent.change(select, { target: { value: '9' } });
	expect(model.value).toBe('');
});
it('retains explicit legacy choices without assuming the first provider', async () => {
	vi.mocked(adminApi.getConfig).mockResolvedValue(FULL_CONFIG);
	render(SpeechToTextConfig);
	const select = (await screen.findByLabelText('Transcription connection')) as HTMLSelectElement;
	expect(select.value).toBe('');
	await fireEvent.change(select, { target: { value: '0' } });
	expect(screen.getByText(/February 26/)).toBeTruthy();
});
