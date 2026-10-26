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
import TaskStepItem from '../TaskStepItem.svelte';
import type { TaskStepInfo } from '#lib/chat/types.ts';

afterEach(() => {
	cleanup();
});

function makeStep(overrides: Partial<TaskStepInfo> = {}): TaskStepInfo {
	return {
		taskId: 'task-1',
		step: 1,
		type: 'tool_call',
		status: 'completed',
		label: 'Searching the web',
		durationMs: 1500,
		...overrides
	};
}

describe('TaskStepItem', () => {
	it('renders step number', () => {
		render(TaskStepItem, { step: makeStep({ step: 3 }) });
		expect(screen.getByText('#3')).toBeTruthy();
	});

	it('renders step label', () => {
		render(TaskStepItem, { step: makeStep({ label: 'Analyzing results' }) });
		expect(screen.getByText('Analyzing results')).toBeTruthy();
	});

	it('falls back to type when label is undefined', () => {
		render(TaskStepItem, { step: makeStep({ label: undefined }) });
		expect(screen.getByText('tool_call')).toBeTruthy();
	});

	it('renders status text', () => {
		render(TaskStepItem, { step: makeStep({ status: 'completed' }) });
		expect(screen.getByText('completed')).toBeTruthy();
	});

	it('renders duration in milliseconds for short durations', () => {
		render(TaskStepItem, { step: makeStep({ durationMs: 450 }) });
		expect(screen.getByText('450ms')).toBeTruthy();
	});

	it('renders duration in seconds for durations >= 1000ms', () => {
		render(TaskStepItem, { step: makeStep({ durationMs: 2500 }) });
		expect(screen.getByText('2.5s')).toBeTruthy();
	});

	it('does not render duration when null', () => {
		render(TaskStepItem, { step: makeStep({ durationMs: undefined }) });
		expect(screen.queryByText(/ms|s$/)).toBeNull();
	});

	it('has a clickable header button', () => {
		render(TaskStepItem, { step: makeStep() });
		const btn = screen.getByRole('button');
		expect(btn).toBeTruthy();
		expect(btn.getAttribute('aria-expanded')).toBe('false');
	});

	it('toggles aria-expanded on click', async () => {
		render(TaskStepItem, { step: makeStep() });
		const btn = screen.getByRole('button');
		expect(btn.getAttribute('aria-expanded')).toBe('false');

		await fireEvent.click(btn);
		expect(btn.getAttribute('aria-expanded')).toBe('true');

		await fireEvent.click(btn);
		expect(btn.getAttribute('aria-expanded')).toBe('false');
	});

	it('applies running class for started status', () => {
		const { container } = render(TaskStepItem, { step: makeStep({ status: 'started' }) });
		const item = container.querySelector('.step-item');
		expect(item?.classList.contains('running')).toBe(true);
	});

	it('applies running class for in_progress status', () => {
		const { container } = render(TaskStepItem, { step: makeStep({ status: 'in_progress' }) });
		const item = container.querySelector('.step-item');
		expect(item?.classList.contains('running')).toBe(true);
	});

	it('applies failed class for failed status', () => {
		const { container } = render(TaskStepItem, { step: makeStep({ status: 'failed' }) });
		const item = container.querySelector('.step-item');
		expect(item?.classList.contains('failed')).toBe(true);
	});

	it('does not apply running or failed class for completed status', () => {
		const { container } = render(TaskStepItem, { step: makeStep({ status: 'completed' }) });
		const item = container.querySelector('.step-item');
		expect(item?.classList.contains('running')).toBe(false);
		expect(item?.classList.contains('failed')).toBe(false);
	});
});
