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

import { it, expect } from 'vitest';
import { integer } from './numbers';
it.each([
	'',
	' ',
	'7abc',
	'-1',
	'0',
	'1.5',
	'1e3',
	'Infinity',
	'NaN',
	'2147483648',
	undefined,
	null,
	21
])('rejects invalid limits %s', (value) => expect(() => integer(value, 1, 20)).toThrow());
it('preserves zero and inclusive boundaries', () => {
	expect(integer('0', 0)).toBe(0);
	expect(integer(' 20 ', 1, 20)).toBe(20);
});
