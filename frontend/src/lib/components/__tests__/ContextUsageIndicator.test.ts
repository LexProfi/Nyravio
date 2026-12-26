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

	it('shows panel with breakdown on click', async () => {
		render(ContextUsageIndicator, {
			usage: makeUsage({ promptTokens: 500, completionTokens: 200, totalTokens: 700 }),
			contextWindow: 4096
		});
		const trigger = screen.getByRole('button');
		await fireEvent.click(trigger);
		expect(screen.getByText('Prompt input')).toBeTruthy();
		expect(screen.getByText('Completion')).toBeTruthy();
		expect(screen.getByText('Remaining window')).toBeTruthy();
	});

	it('shows available tokens in panel', async () => {
		render(ContextUsageIndicator, {
			usage: makeUsage({ totalTokens: 1000 }),
			contextWindow: 4096
		});
		const trigger = screen.getByRole('button');
		await fireEvent.click(trigger);
		expect(screen.getByText('3,096')).toBeTruthy();
	});

	it('caps percentage at 100', () => {
		render(ContextUsageIndicator, {
			usage: makeUsage({ totalTokens: 5000 }),
			contextWindow: 4096
		});
		expect(screen.getByText('100%')).toBeTruthy();
	});

	it('shows "Context filling up" warning at 75%', async () => {
		render(ContextUsageIndicator, {
			usage: makeUsage({ totalTokens: 760 }),
			contextWindow: 1000
		});
		const trigger = screen.getByRole('button');
		await fireEvent.click(trigger);
		expect(screen.getByText('Context filling up')).toBeTruthy();
	});

	it('shows "Context nearly full" warning at 90%', async () => {
		render(ContextUsageIndicator, {
			usage: makeUsage({ totalTokens: 920 }),
			contextWindow: 1000
		});
		const trigger = screen.getByRole('button');
		await fireEvent.click(trigger);
		expect(screen.getByText('Context nearly full')).toBeTruthy();
	});

	it('shows "Context full" warning at 100%', async () => {
		render(ContextUsageIndicator, {
			usage: makeUsage({ totalTokens: 1000 }),
			contextWindow: 1000
		});
		const trigger = screen.getByRole('button');
		await fireEvent.click(trigger);
		expect(screen.getByText('Context full \u2014 oldest messages may be excluded')).toBeTruthy();
	});

	it('shows reasoning tokens when present', async () => {
		render(ContextUsageIndicator, {
			usage: makeUsage({
				reasoningTokens: 150,
				cacheReadTokens: 0,
				reportedTokens: 850,
				totalTokens: 700
			}),
			contextWindow: 4096
		});
		const trigger = screen.getByRole('button');
		await fireEvent.click(trigger);
		expect(screen.getByText('Reasoning')).toBeTruthy();
		expect(screen.getByText('Cache read')).toBeTruthy();
		expect(screen.queryByText('Cache write')).toBeNull();
		expect(screen.getByText('Reported across calls')).toBeTruthy();
	});

	it('shows panel header with context window total', async () => {
		render(ContextUsageIndicator, {
			usage: makeUsage({ totalTokens: 700 }),
			contextWindow: 4096
		});
		const trigger = screen.getByRole('button');
		await fireEvent.click(trigger);
		expect(screen.getByText('Context window')).toBeTruthy();
		expect(screen.getByText('4,096 tokens')).toBeTruthy();
	});
});
