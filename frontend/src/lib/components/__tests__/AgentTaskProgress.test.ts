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
import { render, screen, fireEvent, cleanup } from '@testing-library/svelte';
import AgentTaskProgress from '../AgentTaskProgress.svelte';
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

describe('AgentTaskProgress', () => {
	it('renders state label for running task', () => {
		render(AgentTaskProgress, {
			taskId: 'task-1',
			taskState: 'running',
			steps: []
		});
		expect(screen.getByText('Running')).toBeTruthy();
	});

	it('renders state label for completed task', () => {
		render(AgentTaskProgress, {
			taskId: 'task-1',
			taskState: 'completed',
			steps: []
		});
		expect(screen.getByText('Completed')).toBeTruthy();
	});

	it('renders state label for failed task', () => {
		render(AgentTaskProgress, {
			taskId: 'task-1',
			taskState: 'failed',
			steps: []
		});
		expect(screen.getByText('Failed')).toBeTruthy();
	});

	it('renders state label for cancelled task', () => {
		render(AgentTaskProgress, {
			taskId: 'task-1',
			taskState: 'cancelled',
			steps: []
		});
		expect(screen.getByText('Cancelled')).toBeTruthy();
	});

	it('shows step count when steps present', () => {
		const steps = [
			makeStep({ step: 1, status: 'completed' }),
			makeStep({ step: 2, status: 'started' })
		];
		render(AgentTaskProgress, {
			taskId: 'task-1',
			taskState: 'running',
			steps
		});
		expect(screen.getByText('1/2 steps')).toBeTruthy();
	});

	it('shows cancel button for active task when callback provided', () => {
		render(AgentTaskProgress, {
			taskId: 'task-1',
			taskState: 'running',
			steps: [],
			oncancel: vi.fn()
		});
		expect(screen.getByRole('button', { name: /cancel agent task/i })).toBeTruthy();
	});

	it('hides cancel button for completed task', () => {
		render(AgentTaskProgress, {
			taskId: 'task-1',
			taskState: 'completed',
			steps: [],
			oncancel: vi.fn()
		});
		expect(screen.queryByRole('button', { name: /cancel agent task/i })).toBeNull();
	});

	it('calls oncancel when cancel button clicked', async () => {
		const oncancel = vi.fn();
		render(AgentTaskProgress, {
			taskId: 'task-1',
			taskState: 'running',
			steps: [],
			oncancel
		});
		await fireEvent.click(screen.getByRole('button', { name: /cancel agent task/i }));
		expect(oncancel).toHaveBeenCalledOnce();
	});

	it('renders step items when steps expanded', () => {
		const steps = [
			makeStep({ step: 1, label: 'Searching the web' }),
			makeStep({ step: 2, label: 'Analyzing results' })
		];
		render(AgentTaskProgress, {
			taskId: 'task-1',
			taskState: 'running',
			steps
		});
		expect(screen.getByText('Searching the web')).toBeTruthy();
		expect(screen.getByText('Analyzing results')).toBeTruthy();
	});

	it('collapses steps when toggle clicked', async () => {
		const steps = [makeStep({ step: 1, label: 'Step one' })];
		render(AgentTaskProgress, {
			taskId: 'task-1',
			taskState: 'running',
			steps
		});
		expect(screen.getByText('Step one')).toBeTruthy();

		await fireEvent.click(screen.getByRole('button', { name: /collapse steps/i }));
		expect(screen.queryByText('Step one')).toBeNull();
	});

	it('has ARIA region role', () => {
		render(AgentTaskProgress, {
			taskId: 'task-1',
			taskState: 'running',
			steps: []
		});
		expect(screen.getByRole('region', { name: /agent task progress/i })).toBeTruthy();
	});

	it('shows queued state', () => {
		render(AgentTaskProgress, {
			taskId: 'task-1',
			taskState: 'queued',
			steps: []
		});
		expect(screen.getByText('Queued')).toBeTruthy();
	});

	it('shows awaiting approval state', () => {
		render(AgentTaskProgress, {
			taskId: 'task-1',
			taskState: 'waiting_for_approval',
			steps: []
		});
		expect(screen.getByText('Awaiting approval')).toBeTruthy();
	});
});
