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
import { describe, it, expect } from 'vitest';
import { render, screen } from '@testing-library/svelte';
import CapabilityBadge from '../CapabilityBadge.svelte';
import type { UserFacingCapability } from '#lib/model/types.ts';

describe('CapabilityBadge', () => {
	const capabilities: UserFacingCapability[] = [
		'Vision',
		'Tools',
		'Web',
		'Code',
		'Reasoning',
		'Long context',
		'Image gen',
		'Audio'
	];

	for (const cap of capabilities) {
		it(`renders label for ${cap}`, () => {
			render(CapabilityBadge, { capability: cap });
			expect(screen.getByText(cap)).toBeTruthy();
		});
	}

	it('renders SVG icon', () => {
		const { container } = render(CapabilityBadge, { capability: 'Vision' });
		expect(container.querySelector('svg')).toBeTruthy();
	});

	it('hides label in compact mode', () => {
		render(CapabilityBadge, { capability: 'Vision', compact: true });
		expect(screen.queryByText('Vision')).toBeNull();
	});

	it('has title attribute for tooltip', () => {
		const { container } = render(CapabilityBadge, { capability: 'Code' });
		const badge = container.querySelector('.badge');
		expect(badge?.getAttribute('title')).toBe('Code');
	});

	it('has aria-label on badge', () => {
		const { container } = render(CapabilityBadge, { capability: 'Vision' });
		const badge = container.querySelector('.badge');
		expect(badge?.getAttribute('aria-label')).toBe('Vision');
	});

	it('has aria-label in compact mode for screen readers', () => {
		const { container } = render(CapabilityBadge, { capability: 'Reasoning', compact: true });
		const badge = container.querySelector('.badge');
		expect(badge?.getAttribute('aria-label')).toBe('Reasoning');
	});
});
