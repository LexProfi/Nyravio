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
import { render, screen } from '@testing-library/svelte';
import MemoryRecalledBadge from '../MemoryRecalledBadge.svelte';

describe('MemoryRecalledBadge', () => {
	it('renders nothing when count is 0', () => {
		const { container } = render(MemoryRecalledBadge, { props: { count: 0 } });
		expect(container.querySelector('.memory-recalled-badge')).toBeNull();
	});

	it('renders badge when count > 0', () => {
		render(MemoryRecalledBadge, { props: { count: 3 } });
		expect(screen.getByText('Memory used')).toBeTruthy();
	});

	it('shows singular fact in title', () => {
		render(MemoryRecalledBadge, { props: { count: 1 } });
		const badge = screen.getByText('Memory used');
		expect(badge.getAttribute('title')).toBe('1 memory fact used for this response');
	});

	it('shows plural facts in title', () => {
		render(MemoryRecalledBadge, { props: { count: 5 } });
		const badge = screen.getByText('Memory used');
		expect(badge.getAttribute('title')).toBe('5 memory facts used for this response');
	});

	it('has accessible aria-label', () => {
		render(MemoryRecalledBadge, { props: { count: 3 } });
		const badge = screen.getByText('Memory used');
		expect(badge.getAttribute('aria-label')).toBe('Memory used: 3 facts');
	});
});
