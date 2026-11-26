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

import { SvelteSet } from 'svelte/reactivity';
import type { Notification } from './types.ts';
import { registerSessionStore } from '#lib/session/registry.ts';

const MAX_NOTIFICATIONS = 100;

let notifications: Notification[] = $state([]);

function add(notification: Notification): void {
	notifications = [notification, ...notifications];
	enforce();
}

function markRead(id: string): void {
	notifications = notifications.map((n) => (n.id === id ? { ...n, read: true } : n));
}

function markAllRead(): void {
	notifications = notifications.map((n) => (n.read ? n : { ...n, read: true }));
}

function dismiss(id: string): void {
	notifications = notifications.map((n) => (n.id === id ? { ...n, dismissed: true } : n));
}

function clearOnLogout(): void {
	notifications = [];
}

function enforce(): void {
	if (notifications.length <= MAX_NOTIFICATIONS) return;

	const dismissedIndices: number[] = [];
	const unreadUndismissed: number[] = [];
	const readUndismissed: number[] = [];

	for (let i = notifications.length - 1; i >= 0; i--) {
		const n = notifications[i];
		if (n.dismissed) {
			dismissedIndices.push(i);
		} else if (n.read) {
			readUndismissed.push(i);
		} else {
			unreadUndismissed.push(i);
		}
	}

	const toRemove = new SvelteSet<number>();
	const excess = notifications.length - MAX_NOTIFICATIONS;

	for (const idx of dismissedIndices) {
		if (toRemove.size >= excess) break;
		toRemove.add(idx);
	}
	for (const idx of readUndismissed) {
		if (toRemove.size >= excess) break;
		toRemove.add(idx);
	}
	for (const idx of unreadUndismissed) {
		if (toRemove.size >= excess) break;
		toRemove.add(idx);
	}

	if (toRemove.size > 0) {
		notifications = notifications.filter((_, i) => !toRemove.has(i));
	}
}

registerSessionStore(clearOnLogout);

export const notificationStore = {
	get notifications(): Notification[] {
		return notifications;
	},
	get visible(): Notification[] {
		return notifications.filter((n) => !n.dismissed);
	},
	get unreadCount(): number {
		return notifications.filter((n) => !n.read && !n.dismissed).length;
	},
	add,
	markRead,
	markAllRead,
	dismiss,
	clearOnLogout
};
