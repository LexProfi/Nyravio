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
import { render, screen, fireEvent, cleanup } from '@testing-library/svelte';
import type { Notification, NotificationSeverity } from '../types.ts';

vi.mock('../store.svelte.ts', () => {
	let _notifications: Notification[] = [];
	return {
		notificationStore: {
			get notifications() {
				return _notifications;
			},
			get visible() {
				return _notifications.filter((n: Notification) => !n.dismissed);
			},
			get unreadCount() {
				return _notifications.filter((n: Notification) => !n.read && !n.dismissed).length;
			},
			set _testNotifications(v: Notification[]) {
				_notifications = v;
			},
			add: vi.fn(),
			markRead: vi.fn(),
			markAllRead: vi.fn(),
			dismiss: vi.fn(),
			clearOnLogout: vi.fn()
		}
	};
});

vi.mock('#lib/stores/breakpoint.svelte.ts', () => ({
	breakpointStore: {
		get isCompact() {
			return false;
		},
		get current() {
			return 'expanded';
		},
		get hasPersistentSidebar() {
			return true;
		},
		initialize: vi.fn()
	}
}));

vi.mock('$app/navigation', () => ({
	goto: vi.fn()
}));

import NotificationBell from '../NotificationBell.svelte';
import { notificationStore } from '../store.svelte.ts';

function setNotifications(notifications: Notification[]) {
	(notificationStore as unknown as { _testNotifications: Notification[] })._testNotifications =
		notifications;
}

function makeNotification(overrides: Partial<Notification> = {}): Notification {
	return {
		id: overrides.id ?? crypto.randomUUID(),
		severity: overrides.severity ?? ('info' as NotificationSeverity),
		title: overrides.title ?? 'Test',
		description: overrides.description,
		actionLabel: overrides.actionLabel,
		actionHref: overrides.actionHref,
		read: overrides.read ?? false,
		dismissed: overrides.dismissed ?? false,
		createdAt: overrides.createdAt ?? '2026-06-15T12:00:00Z'
	};
}

afterEach(() => {
	setNotifications([]);
	cleanup();
});

describe('NotificationBell', () => {
	it('renders bell button', () => {
		render(NotificationBell);
		expect(screen.getByRole('button', { name: 'Notifications' })).toBeTruthy();
	});

	it('hides badge when unreadCount is 0', () => {
		setNotifications([]);
		const { container } = render(NotificationBell);
		expect(container.querySelector('.bell-badge')).toBeNull();
	});

	it('shows badge with count when there are unread notifications', () => {
		setNotifications([makeNotification(), makeNotification(), makeNotification()]);
		const { container } = render(NotificationBell);
		const badge = container.querySelector('.bell-badge');
		expect(badge).toBeTruthy();
		expect(badge!.textContent).toBe('3');
	});

	it('shows 99+ for counts over 99', () => {
		setNotifications(Array.from({ length: 100 }, () => makeNotification()));
		const { container } = render(NotificationBell);
		const badge = container.querySelector('.bell-badge');
		expect(badge).toBeTruthy();
		expect(badge!.textContent).toBe('99+');
	});

	it('toggles panel on click', async () => {
		const { container } = render(NotificationBell);
		const button = screen.getByRole('button', { name: 'Notifications' });
		expect(button.getAttribute('aria-expanded')).toBe('false');

		await fireEvent.click(button);
		expect(button.getAttribute('aria-expanded')).toBe('true');

		const panel = container.querySelector('.panel-dropdown');
		expect(panel).toBeTruthy();
	});

	it('has correct aria attributes', () => {
		render(NotificationBell);
		const button = screen.getByRole('button', { name: 'Notifications' });
		expect(button.getAttribute('aria-haspopup')).toBe('true');
		expect(button.getAttribute('aria-expanded')).toBe('false');
	});
});
