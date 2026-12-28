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
import { connectionLabel } from './connection-name.ts';
import type { ProviderConnectionResponse } from './types.ts';
it('disambiguates legacy connections without showing URL credentials or paths', () => {
	const row = {
		connectionIndex: 0,
		providerType: 'LOCAL',
		baseUrl: 'http://example.test:8200/private?key=hidden'
	} as ProviderConnectionResponse;
	expect(connectionLabel(row, [row])).toBe('Local · example.test:8200');
	expect(connectionLabel(row, [row, { ...row, connectionIndex: 1 }])).toBe(
		'Local · example.test:8200 #0'
	);
	expect(connectionLabel({ ...row, connectionName: 'Office' }, [])).toBe(
		'Office · example.test:8200'
	);
});
