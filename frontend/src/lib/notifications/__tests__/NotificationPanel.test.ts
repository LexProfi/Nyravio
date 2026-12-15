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

const { mockMarkAllRead, mockBreakpoint } = vi.hoisted(() => ({
	mockMarkAllRead: vi.fn(),
	mockBreakpoint: { isCompact: false }
}));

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
			markAllRead: mockMarkAllRead,
			dismiss: vi.fn(),
			clearOnLogout: vi.fn()
		}
	};
});

vi.mock('#lib/stores/breakpoint.svelte.ts', () => ({
	breakpointStore: {
		get isCompact() {
			return mockBreakpoint.isCompact;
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

import NotificationPanel from '../NotificationPanel.svelte';
import { notificationStore } from '../store.svelte.ts';

function setNotifications(notifications: Notification[]) {
	(notificationStore as unknown as { _testNotifications: Notification[] })._testNotifications =
		notifications;
}

function makeNotification(overrides: Partial<Notification> = {}): Notification {
	return {
		id: overrides.id ?? crypto.randomUUID(),
		severity: overrides.severity ?? ('info' as NotificationSeverity),
		title: overrides.title ?? 'Test Notification',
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
	mockBreakpoint.isCompact = false;
	vi.clearAllMocks();
	cleanup();
});

describe('NotificationPanel', () => {
	it('shows empty state when no notifications', () => {
		render(NotificationPanel, { onclose: vi.fn() });
		expect(screen.getByText('No notifications')).toBeTruthy();
	});

	it('renders notification list', () => {
		setNotifications([
			makeNotification({ title: 'First notification' }),
			makeNotification({ title: 'Second notification' })
		]);
		render(NotificationPanel, { onclose: vi.fn() });
		expect(screen.getByText('First notification')).toBeTruthy();
		expect(screen.getByText('Second notification')).toBeTruthy();
	});

	it('shows mark all read button when unread exist', () => {
		setNotifications([makeNotification()]);
		render(NotificationPanel, { onclose: vi.fn() });
		expect(screen.getByText('Mark all read')).toBeTruthy();
	});

	it('hides mark all read button when all are read', () => {
		setNotifications([makeNotification({ read: true })]);
		render(NotificationPanel, { onclose: vi.fn() });
		expect(screen.queryByText('Mark all read')).toBeNull();
	});

	it('calls markAllRead when button is clicked', async () => {
		setNotifications([makeNotification()]);
		render(NotificationPanel, { onclose: vi.fn() });
		await fireEvent.click(screen.getByText('Mark all read'));
		expect(mockMarkAllRead).toHaveBeenCalled();
	});

	it('has dialog role and aria-label', () => {
		render(NotificationPanel, { onclose: vi.fn() });
		const dialog = screen.getByRole('dialog');
		expect(dialog).toBeTruthy();
		expect(dialog.getAttribute('aria-label')).toBe('Notifications');
	});

	it('calls onclose on Escape key', async () => {
		const onclose = vi.fn();
		render(NotificationPanel, { onclose });
		await fireEvent.keyDown(window, { key: 'Escape' });
		expect(onclose).toHaveBeenCalled();
	});

	it('renders panel title', () => {
		render(NotificationPanel, { onclose: vi.fn() });
		expect(screen.getByText('Notifications')).toBeTruthy();
	});

	it('shows only unread notifications when Unread is selected', async () => {
		setNotifications([
			makeNotification({ title: 'Unread one' }),
			makeNotification({ title: 'Read one', read: true })
		]);
		render(NotificationPanel, { onclose: vi.fn() });

		await fireEvent.click(screen.getByRole('button', { name: 'Unread' }));

		expect(screen.getByText('Unread one')).toBeTruthy();
		expect(screen.queryByText('Read one')).toBeNull();
	});

	it('shows the unread empty state when every notification is read', async () => {
		setNotifications([makeNotification({ title: 'Read one', read: true })]);
		render(NotificationPanel, { onclose: vi.fn() });

		await fireEvent.click(screen.getByRole('button', { name: 'Unread' }));

		expect(screen.getByText('No unread notifications')).toBeTruthy();
		expect(screen.queryByText('No notifications')).toBeNull();
	});

	it('shows read notifications again when switching back to All', async () => {
		setNotifications([
			makeNotification({ title: 'Unread one' }),
			makeNotification({ title: 'Read one', read: true })
		]);
		render(NotificationPanel, { onclose: vi.fn() });

		const allButton = screen.getByRole('button', { name: 'All' });
		const unreadButton = screen.getByRole('button', { name: 'Unread' });
		expect(allButton.getAttribute('aria-pressed')).toBe('true');

		await fireEvent.click(unreadButton);
		expect(unreadButton.getAttribute('aria-pressed')).toBe('true');
		expect(screen.queryByText('Read one')).toBeNull();

		await fireEvent.click(allButton);
		expect(allButton.getAttribute('aria-pressed')).toBe('true');
		expect(unreadButton.getAttribute('aria-pressed')).toBe('false');
		expect(screen.getByText('Unread one')).toBeTruthy();
		expect(screen.getByText('Read one')).toBeTruthy();
	});

	it('filters unread notifications in the mobile layout', async () => {
		mockBreakpoint.isCompact = true;
		setNotifications([
			makeNotification({ title: 'Unread one' }),
			makeNotification({ title: 'Read one', read: true })
		]);
		render(NotificationPanel, { onclose: vi.fn() });

		expect(screen.getByRole('dialog').getAttribute('aria-modal')).toBe('true');

		await fireEvent.click(screen.getByRole('button', { name: 'Unread' }));

		expect(screen.getByText('Unread one')).toBeTruthy();
		expect(screen.queryByText('Read one')).toBeNull();
	});
});
