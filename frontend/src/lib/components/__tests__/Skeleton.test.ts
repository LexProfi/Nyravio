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
import { render, cleanup } from '@testing-library/svelte';
import Skeleton from '../Skeleton.svelte';

afterEach(() => {
	cleanup();
});

describe('Skeleton', () => {
	it('renders with aria-hidden', () => {
		const { container } = render(Skeleton);
		const el = container.querySelector('.skeleton');
		expect(el).toBeTruthy();
		expect(el?.getAttribute('aria-hidden')).toBe('true');
	});

	it('applies width and height styles', () => {
		const { container } = render(Skeleton, { width: '200px', height: '20px' });
		const el = container.querySelector('.skeleton') as HTMLElement;
		expect(el.style.width).toBe('200px');
		expect(el.style.height).toBe('20px');
	});

	it('applies rounded class', () => {
		const { container } = render(Skeleton, { rounded: true });
		const el = container.querySelector('.skeleton');
		expect(el?.classList.contains('rounded')).toBe(true);
	});

	it('applies circle class', () => {
		const { container } = render(Skeleton, { circle: true });
		const el = container.querySelector('.skeleton');
		expect(el?.classList.contains('circle')).toBe(true);
	});

	it('defaults to 100% width and 1em height', () => {
		const { container } = render(Skeleton);
		const el = container.querySelector('.skeleton') as HTMLElement;
		expect(el.style.width).toBe('100%');
		expect(el.style.height).toBe('1em');
	});
});
