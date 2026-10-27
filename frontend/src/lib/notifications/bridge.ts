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

import type { RealtimeEvent } from '#lib/events/types.ts';
import type { Notification, NotificationSeverity } from './types.ts';

interface EventMapping {
	severity: NotificationSeverity;
	toast: boolean;
	title: (payload: Record<string, unknown>) => string;
	description: (payload: Record<string, unknown>) => string | undefined;
	actionHref: (payload: Record<string, unknown>) => string | undefined;
	actionLabel: (payload: Record<string, unknown>) => string | undefined;
}

const EVENT_MAPPINGS: Record<string, EventMapping> = {
	'thread.title_updated': {
		severity: 'info',
		toast: false,
		title: () => 'Thread titled',
		description: (p) => (typeof p.title === 'string' ? p.title : undefined),
		actionHref: (p) => (typeof p.threadId === 'string' ? `/chat/${p.threadId}` : undefined),
		actionLabel: (p) => (typeof p.threadId === 'string' ? 'Open thread' : undefined)
	},
	'upload.completed': {
		severity: 'success',
		toast: true,
		title: () => 'Upload complete',
		description: (p) => (typeof p.filename === 'string' ? p.filename : undefined),
		actionHref: () => undefined,
		actionLabel: () => undefined
	},
	'agent.task.state_changed': {
		severity: 'info',
		toast: true,
		title: (p) => {
			const state = typeof p.state === 'string' ? p.state : '';
			switch (state) {
				case 'COMPLETED':
					return 'Agent task completed';
				case 'FAILED':
					return 'Agent task failed';
				case 'CANCELLED':
					return 'Agent task cancelled';
				default:
					return 'Agent task updated';
			}
		},
		description: (p) => (typeof p.reason === 'string' ? p.reason : undefined),
		actionHref: (p) => (typeof p.taskId === 'string' ? `/tasks/${p.taskId}` : undefined),
		actionLabel: (p) => (typeof p.taskId === 'string' ? 'View task' : undefined)
	}
};

export function shouldShowToast(eventType: string): boolean {
	return EVENT_MAPPINGS[eventType]?.toast ?? true;
}

export function mapEventToNotification(event: RealtimeEvent): Notification | null {
	if (event.type.startsWith('system.')) return null;

	const mapping = EVENT_MAPPINGS[event.type];
	if (!mapping) return null;

	return {
		id: crypto.randomUUID(),
		severity: mapping.severity,
		title: mapping.title(event.payload),
		description: mapping.description(event.payload),
		actionLabel: mapping.actionLabel(event.payload),
		actionHref: mapping.actionHref(event.payload),
		read: false,
		dismissed: false,
		createdAt: event.timestamp
	};
}
