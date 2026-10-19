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
import { describe, it, expect, afterEach } from 'vitest';
import { render, screen, fireEvent, cleanup } from '@testing-library/svelte';
import ContextUsageIndicator from '../ContextUsageIndicator.svelte';
import type { UsageInfo } from '#lib/chat/types.ts';

afterEach(() => {
	cleanup();
});

function makeUsage(overrides: Partial<UsageInfo> = {}): UsageInfo {
	return {
		promptTokens: 500,
		completionTokens: 200,
		totalTokens: 700,
		...overrides
	};
}

describe('ContextUsageIndicator', () => {
	it('renders nothing when usage is null', () => {
		const { container } = render(ContextUsageIndicator, { usage: null, contextWindow: 4096 });
		expect(container.querySelector('.context-usage')).toBeNull();
	});

	it('renders nothing when contextWindow is null', () => {
		const { container } = render(ContextUsageIndicator, {
			usage: makeUsage(),
			contextWindow: null
		});
		expect(container.querySelector('.context-usage')).toBeNull();
	});

	it('renders nothing when contextWindow is 0', () => {
		const { container } = render(ContextUsageIndicator, {
			usage: makeUsage(),
			contextWindow: 0
		});
		expect(container.querySelector('.context-usage')).toBeNull();
	});

	it('shows percentage label', () => {
		render(ContextUsageIndicator, {
			usage: makeUsage({ totalTokens: 500 }),
			contextWindow: 1000
		});
		expect(screen.getByText('50%')).toBeTruthy();
	});

	it('applies normal style at low usage', () => {
		const { container } = render(ContextUsageIndicator, {
			usage: makeUsage({ totalTokens: 500 }),
			contextWindow: 1000
		});
		expect(container.querySelector('.usage-fill.normal')).toBeTruthy();
	});

	it('applies warning style at 75-90% usage', () => {
		const { container } = render(ContextUsageIndicator, {
			usage: makeUsage({ totalTokens: 800 }),
			contextWindow: 1000
		});
		expect(container.querySelector('.usage-fill.warning')).toBeTruthy();
	});

	it('applies alert style at >=90% usage', () => {
		const { container } = render(ContextUsageIndicator, {
			usage: makeUsage({ totalTokens: 950 }),
			contextWindow: 1000
		});
		expect(container.querySelector('.usage-fill.alert')).toBeTruthy();
	});

	it('shows tooltip with token details on click', async () => {
		render(ContextUsageIndicator, {
			usage: makeUsage({ promptTokens: 500, completionTokens: 200, totalTokens: 700 }),
			contextWindow: 4096
		});
		const trigger = screen.getByRole('button');
		await fireEvent.click(trigger);
		expect(screen.getByText('Total')).toBeTruthy();
		expect(screen.getByText('Prompt')).toBeTruthy();
		expect(screen.getByText('Completion')).toBeTruthy();
	});

	it('caps percentage at 100', () => {
		render(ContextUsageIndicator, {
			usage: makeUsage({ totalTokens: 5000 }),
			contextWindow: 4096
		});
		expect(screen.getByText('100%')).toBeTruthy();
	});
});
