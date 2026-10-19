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

import { describe, it, expect, vi, beforeEach } from 'vitest';
import type { Notification, NotificationSeverity } from '../types';

let counter = 0;

function makeNotification(overrides: Partial<Notification> = {}): Notification {
	counter++;
	return {
		id: overrides.id ?? `n-${counter}`,
		severity: overrides.severity ?? ('info' as NotificationSeverity),
		title: overrides.title ?? `Test notification ${counter}`,
		description: overrides.description,
		actionLabel: overrides.actionLabel,
		actionHref: overrides.actionHref,
		read: overrides.read ?? false,
		dismissed: overrides.dismissed ?? false,
		createdAt: overrides.createdAt ?? '2026-06-15T12:00:00Z'
	};
}

describe('notification store', () => {
	let notificationStore: typeof import('../store.svelte.ts').notificationStore;

	beforeEach(async () => {
		vi.resetModules();
		counter = 0;
		const mod = await import('../store.svelte.ts');
		notificationStore = mod.notificationStore;
		notificationStore.clearOnLogout();
	});

	it('starts with empty state', () => {
		expect(notificationStore.notifications).toEqual([]);
		expect(notificationStore.visible).toEqual([]);
		expect(notificationStore.unreadCount).toBe(0);
	});

	it('add prepends a notification', () => {
		const n1 = makeNotification({ title: 'First' });
		const n2 = makeNotification({ title: 'Second' });

		notificationStore.add(n1);
		notificationStore.add(n2);

		expect(notificationStore.notifications).toHaveLength(2);
		expect(notificationStore.notifications[0].title).toBe('Second');
		expect(notificationStore.notifications[1].title).toBe('First');
	});

	it('markRead sets read flag on matching notification', () => {
		const n = makeNotification();
		notificationStore.add(n);

		expect(notificationStore.unreadCount).toBe(1);
		notificationStore.markRead(n.id);
		expect(notificationStore.unreadCount).toBe(0);
		expect(notificationStore.notifications[0].read).toBe(true);
	});

	it('markRead ignores unknown ids', () => {
		const n = makeNotification();
		notificationStore.add(n);
		notificationStore.markRead('nonexistent');
		expect(notificationStore.unreadCount).toBe(1);
	});

	it('markAllRead marks all notifications as read', () => {
		notificationStore.add(makeNotification());
		notificationStore.add(makeNotification());
		notificationStore.add(makeNotification());

		expect(notificationStore.unreadCount).toBe(3);
		notificationStore.markAllRead();
		expect(notificationStore.unreadCount).toBe(0);
	});

	it('dismiss sets dismissed flag and removes from visible', () => {
		const n = makeNotification();
		notificationStore.add(n);

		expect(notificationStore.visible).toHaveLength(1);
		notificationStore.dismiss(n.id);
		expect(notificationStore.visible).toHaveLength(0);
		expect(notificationStore.notifications).toHaveLength(1);
		expect(notificationStore.notifications[0].dismissed).toBe(true);
	});

	it('unreadCount excludes dismissed notifications', () => {
		const n1 = makeNotification();
		const n2 = makeNotification();
		notificationStore.add(n1);
		notificationStore.add(n2);

		notificationStore.dismiss(n1.id);
		expect(notificationStore.unreadCount).toBe(1);
	});

	it('clearOnLogout empties all notifications', () => {
		notificationStore.add(makeNotification());
		notificationStore.add(makeNotification());
		notificationStore.clearOnLogout();

		expect(notificationStore.notifications).toEqual([]);
		expect(notificationStore.unreadCount).toBe(0);
	});

	it('enforces cap of 100 notifications, evicting dismissed first', () => {
		for (let i = 0; i < 100; i++) {
			notificationStore.add(makeNotification({ dismissed: i < 5 }));
		}
		expect(notificationStore.notifications).toHaveLength(100);

		notificationStore.add(makeNotification({ title: 'Overflow' }));
		expect(notificationStore.notifications).toHaveLength(100);
		expect(notificationStore.notifications[0].title).toBe('Overflow');
	});

	it('enforces cap evicting read before unread', () => {
		for (let i = 0; i < 100; i++) {
			notificationStore.add(makeNotification({ read: i < 10 }));
		}

		notificationStore.add(makeNotification({ title: 'Extra' }));
		expect(notificationStore.notifications).toHaveLength(100);

		const readCount = notificationStore.notifications.filter((n) => n.read).length;
		expect(readCount).toBeLessThan(10);
	});

	it('visible returns only non-dismissed notifications', () => {
		const n1 = makeNotification({ title: 'Keep' });
		const n2 = makeNotification({ title: 'Dismiss' });
		notificationStore.add(n1);
		notificationStore.add(n2);

		notificationStore.dismiss(n2.id);
		expect(notificationStore.visible).toHaveLength(1);
		expect(notificationStore.visible[0].title).toBe('Keep');
	});
});
