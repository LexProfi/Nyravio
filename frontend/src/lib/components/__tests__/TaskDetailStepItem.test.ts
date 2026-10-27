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
import { render, screen, cleanup, fireEvent } from '@testing-library/svelte';
import TaskDetailStepItem from '../TaskDetailStepItem.svelte';
import type { AgentTaskStepInfo } from '#lib/agent/types.ts';

afterEach(() => {
	cleanup();
});

function makeStep(overrides: Partial<AgentTaskStepInfo> = {}): AgentTaskStepInfo {
	return {
		id: 'step-1',
		taskId: 'task-1',
		stepNumber: 1,
		stepType: 'TOOL_CALL',
		status: 'COMPLETED',
		toolName: 'web_search',
		argumentsSummary: null,
		resultSummary: null,
		content: null,
		errorDetail: null,
		durationMs: 1500,
		inputTokens: null,
		outputTokens: null,
		startedAt: null,
		completedAt: null,
		createdAt: '2026-10-26T12:00:00Z',
		...overrides
	};
}

describe('TaskDetailStepItem', () => {
	it('renders step number', () => {
		render(TaskDetailStepItem, { step: makeStep({ stepNumber: 5 }) });
		expect(screen.getByText('#5')).toBeTruthy();
	});

	it('renders label with tool name', () => {
		render(TaskDetailStepItem, {
			step: makeStep({ stepType: 'TOOL_CALL', toolName: 'web_search' })
		});
		expect(screen.getByText('Tool call: web_search')).toBeTruthy();
	});

	it('renders label without tool name', () => {
		render(TaskDetailStepItem, { step: makeStep({ stepType: 'THINKING', toolName: null }) });
		expect(screen.getByText('Thinking')).toBeTruthy();
	});

	it('renders status label', () => {
		render(TaskDetailStepItem, { step: makeStep({ status: 'COMPLETED' }) });
		expect(screen.getByText('Done')).toBeTruthy();
	});

	it('renders duration in milliseconds for short durations', () => {
		render(TaskDetailStepItem, { step: makeStep({ durationMs: 450 }) });
		expect(screen.getByText('450ms')).toBeTruthy();
	});

	it('renders duration in seconds for durations >= 1000ms', () => {
		render(TaskDetailStepItem, { step: makeStep({ durationMs: 2500 }) });
		expect(screen.getByText('2.5s')).toBeTruthy();
	});

	it('does not render duration when null', () => {
		render(TaskDetailStepItem, { step: makeStep({ durationMs: null }) });
		expect(screen.queryByText(/ms$|^\d+\.\d+s$/)).toBeNull();
	});

	it('renders token counts when present', () => {
		render(TaskDetailStepItem, {
			step: makeStep({ inputTokens: 100, outputTokens: 50 })
		});
		expect(screen.getByText('100 in / 50 out')).toBeTruthy();
	});

	it('does not render token display when both null', () => {
		render(TaskDetailStepItem, {
			step: makeStep({ inputTokens: null, outputTokens: null })
		});
		expect(screen.queryByText(/in \/ .* out/)).toBeNull();
	});

	it('has clickable header button when expandable content exists', () => {
		const { container } = render(TaskDetailStepItem, {
			step: makeStep({ argumentsSummary: 'query: test' })
		});
		const button = container.querySelector('.detail-step-header');
		expect(button).toBeTruthy();
		expect(button?.tagName).toBe('BUTTON');
		expect(button?.getAttribute('disabled')).toBeNull();
	});

	it('disables header button when no expandable content', () => {
		const { container } = render(TaskDetailStepItem, {
			step: makeStep()
		});
		const button = container.querySelector('.detail-step-header');
		expect(button?.hasAttribute('disabled')).toBe(true);
	});

	it('toggles expanded state on click', async () => {
		const { container } = render(TaskDetailStepItem, {
			step: makeStep({ argumentsSummary: 'query: test' })
		});
		const button = container.querySelector('.detail-step-header')!;
		expect(button.getAttribute('aria-expanded')).toBe('false');

		await fireEvent.click(button);
		expect(button.getAttribute('aria-expanded')).toBe('true');
		expect(screen.getByText('query: test')).toBeTruthy();

		await fireEvent.click(button);
		expect(button.getAttribute('aria-expanded')).toBe('false');
	});

	it('shows all expandable sections when expanded', async () => {
		const { container } = render(TaskDetailStepItem, {
			step: makeStep({
				argumentsSummary: 'args here',
				resultSummary: 'result here',
				content: 'content here',
				errorDetail: 'error here'
			})
		});
		const button = container.querySelector('.detail-step-header')!;
		await fireEvent.click(button);

		expect(screen.getByText('args here')).toBeTruthy();
		expect(screen.getByText('result here')).toBeTruthy();
		expect(screen.getByText('content here')).toBeTruthy();
		expect(screen.getByText('error here')).toBeTruthy();
	});

	it('applies running class for STARTED status', () => {
		const { container } = render(TaskDetailStepItem, {
			step: makeStep({ status: 'STARTED' })
		});
		const item = container.querySelector('.detail-step');
		expect(item?.classList.contains('running')).toBe(true);
	});

	it('applies failed class for FAILED status', () => {
		const { container } = render(TaskDetailStepItem, {
			step: makeStep({ status: 'FAILED' })
		});
		const item = container.querySelector('.detail-step');
		expect(item?.classList.contains('failed')).toBe(true);
	});

	it('does not apply running or failed for COMPLETED', () => {
		const { container } = render(TaskDetailStepItem, {
			step: makeStep({ status: 'COMPLETED' })
		});
		const item = container.querySelector('.detail-step');
		expect(item?.classList.contains('running')).toBe(false);
		expect(item?.classList.contains('failed')).toBe(false);
	});
});
