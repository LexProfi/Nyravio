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
import { describe, expect, it } from 'vitest';
import { guidance, readiness, type SetupHint } from '../readiness';

describe('workspace generation readiness', () => {
	it.each([
		['connect', 'Connect provider', 'providers'],
		['disabled', 'Manage connections', 'providers'],
		['register', 'Add model', 'models'],
		['unroutable', 'Manage connections', 'providers'],
		['access', 'Continue to workspace', undefined]
	] as const)('uses role-specific guidance for %s', (hint: SetupHint, action, section) => {
		const state = readiness(0, false, '', hint);
		expect(guidance(state, true).action).toBe(action);
		expect(guidance(state, true).section).toBe(section);
		const member = guidance(state, false);
		expect(member.action).toBe('Continue to workspace');
		expect(member.section).toBeUndefined();
	});
	it('keeps authorized models usable during refresh without requiring a default', () => {
		expect(readiness(1, true, '', 'connect')).toBe('ready');
		expect(readiness(0, true, '', 'connect')).toBe('loading');
		expect(readiness(0, false, 'unavailable', 'connect')).toBe('error');
	});
});
