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
import { expect, it } from 'vitest';
import { render } from '@testing-library/svelte';
import SourceCard from '../SourceCard.svelte';

it('exposes only a deliberate outbound link for a web result', () => {
	const source = {
		index: 1,
		title: 'Plan',
		domain: 'market.example',
		url: 'https://market.example/',
		content: 'Market'
	};
	const { container } = render(SourceCard, { source });
	expect(container.querySelector('a')?.href).toBe(source.url);
	expect(container.querySelector('[src]')).toBeNull();
});
