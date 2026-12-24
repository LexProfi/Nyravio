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
import type { ToolCallInfo } from '#lib/chat/types.ts';

export function memoryOutcome(call: Pick<ToolCallInfo, 'name' | 'result'>) {
	const { name, result } = call;
	if ((name !== 'remember' && name !== 'forget') || !result) return;
	if (name === 'remember') {
		if (result === 'stored') return { change: 'Remembered' };
		if (result === 'superseded') return { change: 'Updated' };
		if (result === 'no_change' || result === 'conservative_skip') return { label: 'Unchanged' };
	} else {
		if (result === 'forgotten') return { change: 'Forgotten' };
		if (result === 'already_forgotten' || result === 'no_matches' || result === 'not_found')
			return { label: 'No matching memory' };
		if (result.startsWith('needs_clarification:')) return { label: 'Clarification needed' };
	}
	if (result.startsWith('Error:')) {
		if (result.includes('Memory storage limit reached')) return { failure: 'Memory limit reached' };
		if (result.includes('denied:')) return { failure: 'Memory operation denied' };
		return { failure: 'Memory operation failed' };
	}
}

// Only invalidate mounted views. No fact content or identifiers cross tabs.
const channelName = 'nyravio-memory-changed';
export function memoryChanged(local = true) {
	if (typeof window === 'undefined') return;
	if (local) window.dispatchEvent(new Event(channelName));
	if (typeof BroadcastChannel !== 'undefined') {
		const channel = new BroadcastChannel(channelName);
		channel.postMessage(null);
		channel.close();
	}
}
export function observeMemory(refresh: () => void) {
	window.addEventListener(channelName, refresh);
	const channel =
		typeof BroadcastChannel !== 'undefined' ? new BroadcastChannel(channelName) : null;
	if (channel) channel.onmessage = refresh;
	return () => {
		window.removeEventListener(channelName, refresh);
		channel?.close();
	};
}
