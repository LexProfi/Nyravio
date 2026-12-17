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
import { render, screen, fireEvent, cleanup, waitFor } from '@testing-library/svelte';
import type { Notification, NotificationSeverity } from '../types.ts';

// Only the breakpoint is mocked: these tests use the real, reactive notification
// store so read-state changes propagate to the panel like they do in the app.
vi.mock('#lib/stores/breakpoint.svelte.ts', () => ({
	breakpointStore: {
		get isCompact() {
			return false;
		}
	}
}));

import NotificationPanel from '../NotificationPanel.svelte';
import { notificationStore } from '../store.svelte.ts';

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
	cleanup();
	notificationStore.clearOnLogout();
});

describe('NotificationPanel unread filter with the notification store', () => {
	it('removes a notification from the Unread list when it is marked as read', async () => {
		notificationStore.add(makeNotification({ title: 'Keep me' }));
		notificationStore.add(makeNotification({ title: 'Read me' }));
		render(NotificationPanel, { onclose: vi.fn() });

		await fireEvent.click(screen.getByRole('button', { name: 'Unread' }));
		await fireEvent.click(screen.getByText('Read me'));

		expect(screen.queryByText('Read me')).toBeNull();
		expect(screen.getByText('Keep me')).toBeTruthy();
	});

	it('keeps read notifications under All after Mark all read', async () => {
		notificationStore.add(makeNotification({ title: 'Only one' }));
		render(NotificationPanel, { onclose: vi.fn() });

		await fireEvent.click(screen.getByRole('button', { name: 'Unread' }));
		await fireEvent.click(screen.getByText('Mark all read'));

		expect(screen.getByText('No unread notifications')).toBeTruthy();

		await fireEvent.click(screen.getByRole('button', { name: 'All' }));

		expect(screen.getByText('Only one')).toBeTruthy();
	});
});

describe('NotificationPanel focus when a notification leaves the Unread list', () => {
	function itemButton(title: string): HTMLElement {
		const button = screen.getByText(title).closest('button');
		if (!button) throw new Error(`No button found for notification "${title}"`);
		return button;
	}

	it('moves focus to the next notification', async () => {
		// The store lists the newest notification first: "Read me", then "Keep me".
		notificationStore.add(makeNotification({ title: 'Keep me' }));
		notificationStore.add(makeNotification({ title: 'Read me' }));
		render(NotificationPanel, { onclose: vi.fn() });
		await fireEvent.click(screen.getByRole('button', { name: 'Unread' }));

		const readMe = itemButton('Read me');
		readMe.focus();
		await fireEvent.click(readMe);

		await waitFor(() => expect(document.activeElement).toBe(itemButton('Keep me')));
	});

	it('falls back to the active filter button when the list becomes empty', async () => {
		notificationStore.add(makeNotification({ title: 'Only one' }));
		render(NotificationPanel, { onclose: vi.fn() });
		const unreadFilter = screen.getByRole('button', { name: 'Unread' });
		await fireEvent.click(unreadFilter);

		const onlyOne = itemButton('Only one');
		onlyOne.focus();
		await fireEvent.click(onlyOne);

		expect(screen.getByText('No unread notifications')).toBeTruthy();
		await waitFor(() => expect(document.activeElement).toBe(unreadFilter));
	});
});
