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
import type { ResponsePhase, ToolCallInfo } from './types.ts';

const actions = new Map([
	['read_skill', 'Loading guidance'],
	['web_search', 'Searching the web'],
	['search_memory', 'Searching memory'],
	['remember', 'Saving to memory'],
	['forget', 'Updating memory'],
	['search_conversations', 'Searching conversations'],
	['read_conversation', 'Reading conversation'],
	['read_artifact', 'Reading document'],
	['file_search', 'Searching files'],
	['retrieval', 'Searching knowledge base'],
	['search_knowledge', 'Searching knowledge base'],
	['execute_code', 'Running code'],
	['code_execution', 'Running code'],
	['code_interpreter', 'Running code'],
	['generate_image', 'Generating image'],
	['image_generation', 'Generating image']
]);

export function externalAction(name: string) {
	const match = /^(personal::)?([\p{L}][\p{L}\d ._-]{0,63})::([\w.-]+)$/u.exec(name);
	if (!match || match[2] === 'personal') return null;
	return { personal: !!match[1], server: match[2].trim(), name: match[3] };
}

export function actionLabel(name: string) {
	const label = actions.get(name);
	if (label) return label;
	// Only the server display name in a qualified MCP name is presentation data.
	const operation = externalAction(name);
	return operation && /^[\p{L} .-]{1,32}$/u.test(operation.server)
		? 'Using ' + operation.server
		: 'Running an action';
}

export function activity(phase: ResponsePhase, calls: ToolCallInfo[], since: number) {
	if (phase === 'waiting') return { label: 'Waiting for model...', start: since };
	if (phase === 'slow')
		return { label: 'Still waiting — the model may be under heavy load', start: since };
	if (phase === 'artifact') return { label: 'Generating artifact…', start: since };
	if (phase !== 'tools') return null;
	const running = calls.filter((c) => c.status === 'running' && c.completedAt == null);
	if (running.length)
		return {
			label:
				running.length === 1
					? actionLabel(running[0].name) + '…'
					: 'Running ' + running.length + ' actions…',
			start: Math.min(...running.map((c) => c.startedAt))
		};
	if (calls.some((c) => c.status === 'awaiting_approval')) return null;
	const queued = calls.find((c) => c.status === 'pending');
	if (queued) return { label: 'Preparing an action…', start: queued.startedAt };
	return {
		label: 'Waiting for the next response…',
		start: calls.reduce((time, c) => Math.max(time, c.completedAt ?? 0), since)
	};
}

export function elapsedTime(ms: number) {
	const seconds = Math.max(0, Math.floor(ms / 1000));
	return seconds < 60
		? seconds + 's'
		: Math.floor(seconds / 60) + 'm ' + String(seconds % 60).padStart(2, '0') + 's';
}
