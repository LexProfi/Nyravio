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
import { relevanceTier } from '../types.ts';

describe('relevanceTier', () => {
	it('returns high for similarity >= 0.75', () => {
		expect(relevanceTier(0.85)).toBe('high');
		expect(relevanceTier(0.99)).toBe('high');
		expect(relevanceTier(1.0)).toBe('high');
	});

	it('returns high for exactly 0.75', () => {
		expect(relevanceTier(0.75)).toBe('high');
	});

	it('returns medium for similarity >= 0.5 and < 0.75', () => {
		expect(relevanceTier(0.6)).toBe('medium');
		expect(relevanceTier(0.74)).toBe('medium');
	});

	it('returns medium for exactly 0.5', () => {
		expect(relevanceTier(0.5)).toBe('medium');
	});

	it('returns low for similarity < 0.5', () => {
		expect(relevanceTier(0.49)).toBe('low');
		expect(relevanceTier(0.3)).toBe('low');
	});

	it('returns low for zero', () => {
		expect(relevanceTier(0)).toBe('low');
	});
});
