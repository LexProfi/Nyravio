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
import { render } from '@testing-library/svelte';
import GhostText from '../GhostText.svelte';

describe('GhostText', () => {
	it('renders completion text visible', () => {
		const { container } = render(GhostText, {
			value: 'hello ',
			completion: 'world'
		});
		const completionSpan = container.querySelector('.ghost-completion');
		expect(completionSpan).toBeTruthy();
		expect(completionSpan?.textContent).toBe('world');
	});

	it('echo span reproduces value text', () => {
		const { container } = render(GhostText, {
			value: 'hello ',
			completion: 'world'
		});
		const echoSpan = container.querySelector('.ghost-echo');
		expect(echoSpan).toBeTruthy();
		expect(echoSpan?.textContent).toBe('hello ');
	});

	it('has aria-hidden', () => {
		const { container } = render(GhostText, {
			value: 'test',
			completion: 'ing'
		});
		const ghostDiv = container.querySelector('.ghost-text');
		expect(ghostDiv?.getAttribute('aria-hidden')).toBe('true');
	});

	it('echo span has ghost-echo class for hidden visibility', () => {
		const { container } = render(GhostText, {
			value: 'hello ',
			completion: 'world'
		});
		const echoSpan = container.querySelector('.ghost-echo');
		expect(echoSpan).toBeTruthy();
		expect(echoSpan?.className).toContain('ghost-echo');
	});

	it('applies scroll offset', () => {
		const { container } = render(GhostText, {
			value: 'test',
			completion: 'ing',
			scrollTop: 42
		});
		const ghostDiv = container.querySelector('.ghost-text') as HTMLElement;
		expect(ghostDiv.style.transform).toBe('translateY(-42px)');
	});
});
