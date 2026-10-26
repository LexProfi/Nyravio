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
import { render, screen, cleanup } from '@testing-library/svelte';
import ActiveTaskIndicator from '../ActiveTaskIndicator.svelte';

afterEach(() => {
	cleanup();
});

describe('ActiveTaskIndicator', () => {
	it('renders Running label for running state', () => {
		render(ActiveTaskIndicator, { taskState: 'running', stepCount: 0 });
		expect(screen.getByText('Running')).toBeTruthy();
	});

	it('renders Queued label for queued state', () => {
		render(ActiveTaskIndicator, { taskState: 'queued', stepCount: 0 });
		expect(screen.getByText('Queued')).toBeTruthy();
	});

	it('renders Done label for completed state', () => {
		render(ActiveTaskIndicator, { taskState: 'completed', stepCount: 0 });
		expect(screen.getByText('Done')).toBeTruthy();
	});

	it('renders Failed label for failed state', () => {
		render(ActiveTaskIndicator, { taskState: 'failed', stepCount: 0 });
		expect(screen.getByText('Failed')).toBeTruthy();
	});

	it('renders Cancelled label for cancelled state', () => {
		render(ActiveTaskIndicator, { taskState: 'cancelled', stepCount: 0 });
		expect(screen.getByText('Cancelled')).toBeTruthy();
	});

	it('renders Approval label for waiting_for_approval state', () => {
		render(ActiveTaskIndicator, { taskState: 'waiting_for_approval', stepCount: 0 });
		expect(screen.getByText('Approval')).toBeTruthy();
	});

	it('shows step count when > 0', () => {
		render(ActiveTaskIndicator, { taskState: 'running', stepCount: 5 });
		expect(screen.getByText('5')).toBeTruthy();
	});

	it('hides step count when 0', () => {
		render(ActiveTaskIndicator, { taskState: 'running', stepCount: 0 });
		expect(screen.queryByText('0')).toBeNull();
	});

	it('has role=status with aria-label', () => {
		render(ActiveTaskIndicator, { taskState: 'running', stepCount: 0 });
		expect(screen.getByRole('status', { name: /agent task/i })).toBeTruthy();
	});

	it('includes task state in aria-label', () => {
		render(ActiveTaskIndicator, { taskState: 'running', stepCount: 0 });
		const el = screen.getByRole('status', { name: /agent task/i });
		expect(el.getAttribute('aria-label')).toBe('Agent task: Running');
	});

	it('applies active class for running state', () => {
		const { container } = render(ActiveTaskIndicator, { taskState: 'running', stepCount: 0 });
		const el = container.querySelector('.active-task-indicator');
		expect(el?.classList.contains('active')).toBe(true);
	});

	it('applies completed class for completed state', () => {
		const { container } = render(ActiveTaskIndicator, {
			taskState: 'completed',
			stepCount: 0
		});
		const el = container.querySelector('.active-task-indicator');
		expect(el?.classList.contains('completed')).toBe(true);
	});

	it('applies failed class for failed state', () => {
		const { container } = render(ActiveTaskIndicator, { taskState: 'failed', stepCount: 0 });
		const el = container.querySelector('.active-task-indicator');
		expect(el?.classList.contains('failed')).toBe(true);
	});
});
