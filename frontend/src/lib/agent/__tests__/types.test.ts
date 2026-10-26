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

import { describe, it, expect } from 'vitest';
import {
	isTerminalState,
	isActiveState,
	taskStateLabel,
	stepTypeLabel,
	stepTypeIcon,
	type TaskState,
	type TaskStepType
} from '../types.ts';

describe('isTerminalState', () => {
	it.each([
		['COMPLETED', true],
		['FAILED', true],
		['CANCELLED', true],
		['QUEUED', false],
		['RUNNING', false],
		['WAITING_FOR_APPROVAL', false]
	] as [TaskState, boolean][])('%s → %s', (state, expected) => {
		expect(isTerminalState(state)).toBe(expected);
	});
});

describe('isActiveState', () => {
	it.each([
		['QUEUED', true],
		['RUNNING', true],
		['WAITING_FOR_APPROVAL', true],
		['COMPLETED', false],
		['FAILED', false],
		['CANCELLED', false]
	] as [TaskState, boolean][])('%s → %s', (state, expected) => {
		expect(isActiveState(state)).toBe(expected);
	});
});

describe('taskStateLabel', () => {
	it.each([
		['QUEUED', 'Queued'],
		['RUNNING', 'Running'],
		['WAITING_FOR_APPROVAL', 'Awaiting approval'],
		['COMPLETED', 'Completed'],
		['FAILED', 'Failed'],
		['CANCELLED', 'Cancelled']
	] as [TaskState, string][])('%s → "%s"', (state, label) => {
		expect(taskStateLabel(state)).toBe(label);
	});
});

describe('stepTypeLabel', () => {
	it.each([
		['THINKING', 'Thinking'],
		['TOOL_CALL', 'Tool call'],
		['TOOL_RESULT', 'Tool result'],
		['CONTENT', 'Content'],
		['APPROVAL_REQUEST', 'Approval request'],
		['ERROR', 'Error']
	] as [TaskStepType, string][])('%s → "%s"', (type, label) => {
		expect(stepTypeLabel(type)).toBe(label);
	});
});

describe('stepTypeIcon', () => {
	it.each([
		['THINKING', 'brain'],
		['TOOL_CALL', 'wrench'],
		['TOOL_RESULT', 'check'],
		['CONTENT', 'text'],
		['APPROVAL_REQUEST', 'shield'],
		['ERROR', 'alert']
	] as [TaskStepType, string][])('%s → "%s"', (type, icon) => {
		expect(stepTypeIcon(type)).toBe(icon);
	});
});
