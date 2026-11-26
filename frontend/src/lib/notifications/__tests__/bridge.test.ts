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
import { mapEventToNotification, shouldShowToast } from '../bridge';
import type { RealtimeEvent } from '#lib/events/types.ts';

function makeEvent(type: string, payload: Record<string, unknown> = {}): RealtimeEvent {
	return {
		id: '1',
		type,
		timestamp: '2026-06-15T12:00:00Z',
		payload
	};
}

describe('mapEventToNotification', () => {
	it('maps thread.title_updated to info notification', () => {
		const event = makeEvent('thread.title_updated', {
			threadId: 't-1',
			title: 'My Conversation'
		});

		const result = mapEventToNotification(event);
		expect(result).not.toBeNull();
		expect(result!.severity).toBe('info');
		expect(result!.title).toBe('Thread titled');
		expect(result!.description).toBe('My Conversation');
		expect(result!.actionHref).toBe('/chat/t-1');
		expect(result!.actionLabel).toBe('Open thread');
		expect(result!.read).toBe(false);
		expect(result!.dismissed).toBe(false);
		expect(result!.createdAt).toBe('2026-06-15T12:00:00Z');
	});

	it('maps upload.completed to success notification', () => {
		const event = makeEvent('upload.completed', {
			filename: 'report.pdf'
		});

		const result = mapEventToNotification(event);
		expect(result).not.toBeNull();
		expect(result!.severity).toBe('success');
		expect(result!.title).toBe('Upload complete');
		expect(result!.description).toBe('report.pdf');
		expect(result!.actionHref).toBeUndefined();
		expect(result!.actionLabel).toBeUndefined();
	});

	it('returns null for system.connected events', () => {
		expect(mapEventToNotification(makeEvent('system.connected'))).toBeNull();
	});

	it('returns null for system.gap events', () => {
		expect(mapEventToNotification(makeEvent('system.gap'))).toBeNull();
	});

	it('returns null for system.shutting_down events', () => {
		expect(mapEventToNotification(makeEvent('system.shutting_down'))).toBeNull();
	});

	it('maps agent.task.state_changed COMPLETED', () => {
		const event = makeEvent('agent.task.state_changed', {
			taskId: 'task-1',
			state: 'COMPLETED'
		});
		const result = mapEventToNotification(event);
		expect(result).not.toBeNull();
		expect(result!.severity).toBe('info');
		expect(result!.title).toBe('Agent task completed');
		expect(result!.description).toBeUndefined();
	});

	it('maps agent.task.state_changed FAILED with reason', () => {
		const event = makeEvent('agent.task.state_changed', {
			taskId: 'task-1',
			state: 'FAILED',
			reason: 'Provider timeout'
		});
		const result = mapEventToNotification(event);
		expect(result).not.toBeNull();
		expect(result!.title).toBe('Agent task failed');
		expect(result!.description).toBe('Provider timeout');
	});

	it('maps agent.task.state_changed CANCELLED', () => {
		const event = makeEvent('agent.task.state_changed', {
			taskId: 'task-1',
			state: 'CANCELLED',
			reason: 'User requested'
		});
		const result = mapEventToNotification(event);
		expect(result).not.toBeNull();
		expect(result!.title).toBe('Agent task cancelled');
		expect(result!.description).toBe('User requested');
	});

	it('maps agent.task.state_changed unknown state', () => {
		const event = makeEvent('agent.task.state_changed', {
			taskId: 'task-1',
			state: 'RUNNING'
		});
		const result = mapEventToNotification(event);
		expect(result).not.toBeNull();
		expect(result!.title).toBe('Agent task updated');
	});

	it('returns null for unknown event types', () => {
		expect(mapEventToNotification(makeEvent('some.unknown.event'))).toBeNull();
	});

	it('handles missing payload fields gracefully', () => {
		const event = makeEvent('thread.title_updated', {});
		const result = mapEventToNotification(event);

		expect(result).not.toBeNull();
		expect(result!.description).toBeUndefined();
		expect(result!.actionHref).toBeUndefined();
	});

	it('generates unique ids for each notification', () => {
		const event = makeEvent('thread.title_updated', { threadId: 't-1', title: 'Test' });
		const n1 = mapEventToNotification(event);
		const n2 = mapEventToNotification(event);

		expect(n1!.id).not.toBe(n2!.id);
	});

	it('uses event timestamp as createdAt', () => {
		const event = makeEvent('upload.completed', { filename: 'a.txt' });
		event.timestamp = '2026-12-25T00:00:00Z';
		const result = mapEventToNotification(event);

		expect(result!.createdAt).toBe('2026-12-25T00:00:00Z');
	});
});

describe('shouldShowToast', () => {
	it('returns false for thread.title_updated', () => {
		expect(shouldShowToast('thread.title_updated')).toBe(false);
	});

	it('returns true for upload.completed', () => {
		expect(shouldShowToast('upload.completed')).toBe(true);
	});

	it('returns true for unknown event types', () => {
		expect(shouldShowToast('some.unknown.event')).toBe(true);
	});
});
