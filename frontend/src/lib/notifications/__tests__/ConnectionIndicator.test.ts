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
import { describe, it, expect, vi, afterEach } from 'vitest';
import { render, screen, cleanup } from '@testing-library/svelte';
import type { ConnectionState } from '#lib/events/types.ts';

vi.mock('#lib/events/store.svelte.ts', () => {
	let _state: ConnectionState = 'disconnected';
	return {
		eventStore: {
			get connectionState() {
				return _state;
			},
			set _testConnectionState(v: ConnectionState) {
				_state = v;
			},
			subscribe: vi.fn(() => () => {}),
			connect: vi.fn(),
			disconnect: vi.fn(),
			clearOnLogout: vi.fn()
		}
	};
});

import ConnectionIndicator from '../ConnectionIndicator.svelte';
import { eventStore } from '#lib/events/store.svelte.ts';

afterEach(() => {
	cleanup();
});

function setConnectionState(state: ConnectionState) {
	(eventStore as unknown as { _testConnectionState: ConnectionState })._testConnectionState =
		state;
}

describe('ConnectionIndicator', () => {
	it('renders with connected state', () => {
		setConnectionState('connected');
		const { container } = render(ConnectionIndicator);
		const indicator = screen.getByRole('status');
		expect(indicator).toBeTruthy();
		expect(indicator.getAttribute('aria-label')).toBe('Connected');
		expect(container.querySelector('.connected')).toBeTruthy();
	});

	it('renders with connecting state', () => {
		setConnectionState('connecting');
		const { container } = render(ConnectionIndicator);
		const indicator = screen.getByRole('status');
		expect(indicator.getAttribute('aria-label')).toBe('Connecting');
		expect(container.querySelector('.connecting')).toBeTruthy();
	});

	it('renders with reconnecting state', () => {
		setConnectionState('reconnecting');
		const { container } = render(ConnectionIndicator);
		const indicator = screen.getByRole('status');
		expect(indicator.getAttribute('aria-label')).toBe('Reconnecting');
		expect(container.querySelector('.reconnecting')).toBeTruthy();
	});

	it('renders with disconnected state', () => {
		setConnectionState('disconnected');
		const { container } = render(ConnectionIndicator);
		const indicator = screen.getByRole('status');
		expect(indicator.getAttribute('aria-label')).toBe('Disconnected');
		expect(container.querySelector('.disconnected')).toBeTruthy();
	});

	it('has title attribute matching the label', () => {
		setConnectionState('connected');
		render(ConnectionIndicator);
		const indicator = screen.getByRole('status');
		expect(indicator.getAttribute('title')).toBe('Connected');
	});

	it('contains indicator dot element', () => {
		setConnectionState('connected');
		const { container } = render(ConnectionIndicator);
		expect(container.querySelector('.indicator-dot')).toBeTruthy();
	});
});
