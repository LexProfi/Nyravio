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
import { it, expect, vi, afterEach } from 'vitest';
import { render, screen, cleanup } from '@testing-library/svelte';

import CapacityPreview from './CapacityPreview.svelte';
import { ModelSource } from './model-source.svelte.ts';
import { api } from '#lib/api/client.ts';

vi.mock('#lib/api/client.ts', () => ({ api: { get: vi.fn() } }));
afterEach(() => {
	cleanup();
	vi.resetAllMocks();
});

it.each([0, 8192])(
	'shows reserve separately from the output ceiling and server target %s',
	async (generationTarget) => {
		vi.mocked(api.get).mockResolvedValue({
			global: 128000,
			effective: 128000,
			reserve: generationTarget || 4096,
			automaticMaximum: 8192,
			generationTarget,
			input: 128000 - (generationTarget || 4096)
		});
		const source = new ModelSource({
			displayName: 'Test',
			baseModelId: 'model',
			contextWindow: '1000000',
			maxOutputTokens: '128000'
		});
		render(CapacityPreview, { props: { context: '1000000', output: '128000', source } });
		const text = await screen.findByText(/Automatic chat output/);
		expect(text.textContent).toContain('up to 8192 tokens');
		expect(text.textContent).toContain(generationTarget ? 'Server target' : 'Extra output');
	}
);
